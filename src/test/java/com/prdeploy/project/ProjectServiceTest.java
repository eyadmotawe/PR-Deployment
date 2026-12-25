package com.prdeploy.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.DomainException;
import com.prdeploy.deployment.Deployment;
import com.prdeploy.deployment.DeploymentService;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.Organization;
import com.prdeploy.organization.OrganizationService;
import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class ProjectServiceTest {

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private UserService userService;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private DeploymentService deploymentService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User alice;
    private User bob;
    private User charlie;
    private Organization orgA;
    private Organization orgB;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
        alice = userService.registerUser(1L, "alice", "Alice", "https://avatars.githubusercontent.com/u/1");
        bob = userService.registerUser(2L, "bob", "Bob", "https://avatars.githubusercontent.com/u/2");
        charlie = userService.registerUser(3L, "charlie", "Charlie", "https://avatars.githubusercontent.com/u/3");

        orgA = organizationService.createOrganization(alice, "Org A", "org-a");
        organizationService.addMember(orgA.id(), alice.id(), "bob", OrgRole.MEMBER);
        orgB = organizationService.createOrganization(charlie, "Org B", "org-b");
    }

    @Test
    void createProjectNormalizesNameAndRepoUrl() {
        Project created = projectService.createProject(
                orgA.id(),
                alice.id(),
                "  Web App  ",
                "https://github.com/Acme/Web-App.git"
        );

        assertNotNull(created.id());
        assertNotNull(created.createdAt());
        assertEquals(orgA.id(), created.organizationId());
        assertEquals("Web App", created.name());
        assertEquals("https://github.com/acme/web-app", created.repoUrl());
        assertEquals(List.of(created), projectService.listProjects(orgA.id(), alice.id()));
        assertEquals(List.of(created), projectService.listProjects(orgA.id(), bob.id()));
    }

    @Test
    void duplicateRepoUrlRejectedInSameOrgButAllowedInDifferentOrg() {
        projectService.createProject(orgA.id(), alice.id(), "App 1", "https://github.com/Acme/App.git");

        DomainException conflict = assertThrows(
                DomainException.class,
                () -> projectService.createProject(orgA.id(), alice.id(), "App 2", "https://github.com/acme/app/")
        );
        assertEquals(DomainException.Reason.CONFLICT, conflict.reason());

        Project inOrgB = projectService.createProject(orgB.id(), charlie.id(), "App B", "https://github.com/acme/app");
        assertEquals(orgB.id(), inOrgB.organizationId());
    }

    @Test
    void memberCanListProjectsButCannotCreateOrDelete() {
        Project project = projectService.createProject(orgA.id(), alice.id(), "App", "https://github.com/acme/app");

        assertEquals(List.of(project), projectService.listProjects(orgA.id(), bob.id()));

        DomainException createEx = assertThrows(
                DomainException.class,
                () -> projectService.createProject(orgA.id(), bob.id(), "Other", "https://github.com/acme/other")
        );
        DomainException deleteEx = assertThrows(
                DomainException.class,
                () -> projectService.deleteProject(orgA.id(), bob.id(), project.id())
        );

        assertEquals(DomainException.Reason.FORBIDDEN, createEx.reason());
        assertEquals(DomainException.Reason.FORBIDDEN, deleteEx.reason());
    }

    @Test
    void nonMemberGetsNotFoundOnAllOperations() {
        Project project = projectService.createProject(orgA.id(), alice.id(), "App", "https://github.com/acme/app");

        DomainException createEx = assertThrows(
                DomainException.class,
                () -> projectService.createProject(orgA.id(), charlie.id(), "Other", "https://github.com/acme/other")
        );
        DomainException listEx = assertThrows(
                DomainException.class,
                () -> projectService.listProjects(orgA.id(), charlie.id())
        );
        DomainException deleteEx = assertThrows(
                DomainException.class,
                () -> projectService.deleteProject(orgA.id(), charlie.id(), project.id())
        );

        assertEquals(DomainException.Reason.NOT_FOUND, createEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, listEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, deleteEx.reason());
    }

    @Test
    void deleteProjectBlocksCrossOrgIdor() {
        Project orgBProject = projectService.createProject(orgB.id(), charlie.id(), "B App", "https://github.com/orgb/app");

        DomainException ex = assertThrows(
                DomainException.class,
                () -> projectService.deleteProject(orgA.id(), alice.id(), orgBProject.id())
        );

        assertEquals(DomainException.Reason.NOT_FOUND, ex.reason());
        assertEquals(List.of(orgBProject), projectService.listProjects(orgB.id(), charlie.id()));
    }

    @Test
    void deleteProjectRemovesProjectCascadesDeploymentsAndRejectsMissingProject() {
        Project project = projectService.createProject(orgA.id(), alice.id(), "App", "https://github.com/acme/app");
        Deployment deployment = deploymentService.createDeployment(project.id(), alice.id(), 42, "deadbeef");

        projectService.deleteProject(orgA.id(), alice.id(), project.id());

        assertTrue(projectService.listProjects(orgA.id(), alice.id()).isEmpty());
        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deployments WHERE id = ?",
                Integer.class,
                deployment.id()
        );
        assertEquals(0, remaining);

        DomainException secondDelete = assertThrows(
                DomainException.class,
                () -> projectService.deleteProject(orgA.id(), alice.id(), project.id())
        );
        assertEquals(DomainException.Reason.NOT_FOUND, secondDelete.reason());
    }

    @Test
    void requireProjectAccessAndAdminEnforceTenantIsolation() {
        Project project = projectService.createProject(orgA.id(), alice.id(), "App", "https://github.com/acme/app");

        ProjectService.ProjectAccess adminAccess = projectService.requireProjectAccess(project.id(), alice.id());
        ProjectService.ProjectAccess memberAccess = projectService.requireProjectAccess(project.id(), bob.id());
        assertEquals(OrgRole.ADMIN, adminAccess.role());
        assertEquals(OrgRole.MEMBER, memberAccess.role());
        assertEquals(project, projectService.requireProjectAdmin(project.id(), alice.id()));

        DomainException memberAdminEx = assertThrows(
                DomainException.class,
                () -> projectService.requireProjectAdmin(project.id(), bob.id())
        );
        DomainException nonMemberAccessEx = assertThrows(
                DomainException.class,
                () -> projectService.requireProjectAccess(project.id(), charlie.id())
        );
        DomainException missingProjectEx = assertThrows(
                DomainException.class,
                () -> projectService.requireProjectAccess(UUID.randomUUID(), alice.id())
        );

        assertEquals(DomainException.Reason.FORBIDDEN, memberAdminEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, nonMemberAccessEx.reason());
        assertEquals("Project not found", nonMemberAccessEx.getMessage());
        assertEquals(DomainException.Reason.NOT_FOUND, missingProjectEx.reason());
    }

    @Test
    void createProjectRejectsUnsafeRepoUrls() {
        assertThrows(IllegalArgumentException.class,
                () -> projectService.createProject(orgA.id(), alice.id(), "App", "http://github.com/acme/app"));
        assertThrows(IllegalArgumentException.class,
                () -> projectService.createProject(orgA.id(), alice.id(), "App", "file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class,
                () -> projectService.createProject(orgA.id(), alice.id(), "App", "--upload-pack=evil"));
        assertThrows(IllegalArgumentException.class,
                () -> projectService.createProject(orgA.id(), alice.id(), "App", "https://github.com/acme/.."));
    }

    @Test
    void databaseUniqueConstraintRejectsDuplicateRepoPerOrg() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        projectRepository.saveAndFlush(
                new ProjectEntity(UUID.randomUUID(), orgA.id(), "App 1", "https://github.com/acme/dup", now)
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> projectRepository.saveAndFlush(
                        new ProjectEntity(UUID.randomUUID(), orgA.id(), "App 2", "https://github.com/acme/dup", now)
                )
        );
    }
}
