package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.organization.Organization;
import com.prdeploy.organization.OrganizationService;
import com.prdeploy.project.Project;
import com.prdeploy.project.ProjectService;
import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class DeploymentBuildServiceTest {

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private UserService userService;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private DeploymentService deploymentService;

    @Autowired
    private DeploymentRepository deploymentRepository;

    @Autowired
    private DeploymentBuildService buildService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoBean
    private DockerBuildRunner dockerBuildRunner;

    @MockitoBean
    private NginxRouteManager nginxRouteManager;

    private User admin;
    private Project project;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
        admin = userService.registerUser(5001L, "build-admin", "Build Admin", null);
        Organization org = organizationService.createOrganization(admin, "Build Org", "build-org");
        project = projectService.createProject(org.id(), admin.id(), "Web", "https://github.com/build-org/web");
    }

    @Test
    void successfulBuildTransitionsToReadySetsUrlAndSupersedesPreviousReady() {
        Deployment first = deploymentService.createDeployment(project.id(), admin.id(), 42, "1111111");
        Deployment second = deploymentService.createDeployment(project.id(), admin.id(), 42, "2222222");

        when(dockerBuildRunner.buildAndStart(any(), any(), anyString(), anyInt(), anyString()))
                .thenReturn(new DockerBuildRunner.BuildResult(true, "==> build ok\n"));

        buildService.executeBuild(first.id());
        Deployment firstAfter = deploymentService.getDeployment(first.id(), admin.id());
        assertEquals(DeploymentStatus.READY, firstAfter.status());
        assertEquals(
                PreviewNaming.previewUrl(project.id(), 42, "localhost", 80),
                firstAfter.previewUrl()
        );
        assertEquals("==> build ok\n", firstAfter.buildLogs());

        buildService.executeBuild(second.id());
        Deployment firstSuperseded = deploymentService.getDeployment(first.id(), admin.id());
        Deployment secondReady = deploymentService.getDeployment(second.id(), admin.id());

        assertEquals(DeploymentStatus.DESTROYED, firstSuperseded.status());
        assertEquals(DeploymentStatus.READY, secondReady.status());
        verify(nginxRouteManager, org.mockito.Mockito.times(2)).upsertRoute(project.id(), 42);
    }

    @Test
    void failedDockerBuildTransitionsToFailedAndSkipsNginx() {
        Deployment dep = deploymentService.createDeployment(project.id(), admin.id(), 12, "deadbeef");

        when(dockerBuildRunner.buildAndStart(any(), any(), anyString(), anyInt(), anyString()))
                .thenReturn(new DockerBuildRunner.BuildResult(false, "==> docker build failed\n"));

        buildService.executeBuild(dep.id());

        Deployment updated = deploymentService.getDeployment(dep.id(), admin.id());
        assertEquals(DeploymentStatus.FAILED, updated.status());
        assertNull(updated.previewUrl());
        assertTrue(updated.buildLogs().contains("docker build failed"));
        verify(nginxRouteManager, never()).upsertRoute(any(), anyInt());
    }

    @Test
    void failedNginxReloadTearsDownContainerAndMarksFailed() {
        Deployment dep = deploymentService.createDeployment(project.id(), admin.id(), 19, "cafebabe");

        when(dockerBuildRunner.buildAndStart(any(), any(), anyString(), anyInt(), anyString()))
                .thenReturn(new DockerBuildRunner.BuildResult(true, "==> container started\n"));
        doThrow(new IllegalStateException("nginx -t failed"))
                .when(nginxRouteManager).upsertRoute(project.id(), 19);

        buildService.executeBuild(dep.id());

        Deployment updated = deploymentService.getDeployment(dep.id(), admin.id());
        assertEquals(DeploymentStatus.FAILED, updated.status());
        assertNull(updated.previewUrl());
        assertTrue(updated.buildLogs().contains("nginx -t failed"));
        verify(dockerBuildRunner).teardownPreview(project.id(), 19);
    }

    @Test
    void cleansUpNewlyBuiltContainerIfDeploymentDeletedMidBuild() {
        Deployment dep = deploymentService.createDeployment(project.id(), admin.id(), 55, "abcdef1");

        when(dockerBuildRunner.buildAndStart(any(), any(), anyString(), anyInt(), anyString()))
                .thenAnswer(inv -> {
                    deploymentRepository.deleteById(dep.id());
                    return new DockerBuildRunner.BuildResult(true, "==> ok\n");
                });

        buildService.executeBuild(dep.id());

        verify(nginxRouteManager).removeRoute(project.id(), 55);
        verify(dockerBuildRunner).teardownPreview(project.id(), 55);
    }

    @Test
    void ignoresNonQueuedDeployments() {
        Deployment dep = deploymentService.createWebhookDeployment(project.id(), 77, "abcdef1", null, false);
        assertEquals(DeploymentStatus.PENDING_APPROVAL, dep.status());

        buildService.executeBuild(dep.id());

        assertEquals(DeploymentStatus.PENDING_APPROVAL, deploymentService.getDeployment(dep.id(), admin.id()).status());
        verify(dockerBuildRunner, never()).buildAndStart(any(), any(), anyString(), anyInt(), anyString());
    }

    @Test
    void startupRecoveryMarksStuckBuildingRowsAsFailed() {
        Deployment dep = deploymentService.createDeployment(project.id(), admin.id(), 88, "abcdef1");
        DeploymentEntity entity = deploymentRepository.findById(dep.id()).orElseThrow();
        entity.transitionTo(DeploymentStatus.BUILDING);
        deploymentRepository.saveAndFlush(entity);

        DeploymentBuildService enabledBuildService = new DeploymentBuildService(
                deploymentRepository,
                projectService,
                dockerBuildRunner,
                nginxRouteManager,
                transactionTemplate,
                true,
                "localhost",
                80
        );
        enabledBuildService.recoverOrphanedBuilds();

        Deployment recovered = deploymentService.getDeployment(dep.id(), admin.id());
        assertEquals(DeploymentStatus.FAILED, recovered.status());
        assertTrue(recovered.buildLogs().contains("interrupted by server restart"));
    }
}
