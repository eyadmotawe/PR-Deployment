package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.DomainException;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.Organization;
import com.prdeploy.organization.OrganizationService;
import com.prdeploy.project.Project;
import com.prdeploy.project.ProjectService;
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

@SpringBootTest
class DeploymentServiceTest {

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

    private User alice;
    private User bob;
    private User charlie;
    private Project project;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
        alice = userService.registerUser(1L, "alice", "Alice", "https://avatars.githubusercontent.com/u/1");
        bob = userService.registerUser(2L, "bob", "Bob", "https://avatars.githubusercontent.com/u/2");
        charlie = userService.registerUser(3L, "charlie", "Charlie", "https://avatars.githubusercontent.com/u/3");

        Organization org = organizationService.createOrganization(alice, "Acme", "acme");
        organizationService.addMember(org.id(), alice.id(), "bob", OrgRole.MEMBER);
        project = projectService.createProject(org.id(), alice.id(), "Web", "https://github.com/acme/web");
    }

    @Test
    void memberSubmitCreatesPendingApprovalAndAdminSubmitQueuesImmediately() {
        Deployment memberDep = deploymentService.createDeployment(project.id(), bob.id(), 42, "ABCDEF1234");
        Deployment adminDep = deploymentService.createDeployment(project.id(), alice.id(), 43, "1234567");

        assertNotNull(memberDep.id());
        assertEquals(DeploymentStatus.PENDING_APPROVAL, memberDep.status());
        assertEquals(bob.id(), memberDep.requestedBy());
        assertNull(memberDep.approvedBy());
        assertEquals("abcdef1234", memberDep.commitSha());

        assertEquals(DeploymentStatus.QUEUED, adminDep.status());
        assertEquals(alice.id(), adminDep.requestedBy());
        assertEquals(alice.id(), adminDep.approvedBy());

        List<Deployment> listed = deploymentService.listByProject(project.id(), bob.id());
        assertEquals(2, listed.size());
        assertTrue(listed.contains(memberDep));
        assertTrue(listed.contains(adminDep));
    }

    @Test
    void adminCanApprovePendingDeploymentOnceAndCannotRejectAfter() {
        Deployment pending = deploymentService.createDeployment(project.id(), bob.id(), 10, "deadbeef");

        Deployment approved = deploymentService.approve(pending.id(), alice.id());
        assertEquals(DeploymentStatus.QUEUED, approved.status());
        assertEquals(bob.id(), approved.requestedBy());
        assertEquals(alice.id(), approved.approvedBy());
        assertEquals(pending.createdAt(), approved.createdAt());
        assertEquals(approved, deploymentService.getDeployment(pending.id(), bob.id()));

        DomainException secondApprove = assertThrows(
                DomainException.class,
                () -> deploymentService.approve(pending.id(), alice.id())
        );
        DomainException rejectAfterApprove = assertThrows(
                DomainException.class,
                () -> deploymentService.reject(pending.id(), alice.id())
        );

        assertEquals(DomainException.Reason.CONFLICT, secondApprove.reason());
        assertEquals(DomainException.Reason.CONFLICT, rejectAfterApprove.reason());
    }

    @Test
    void adminCanRejectPendingDeploymentOnceAndCannotApproveAfter() {
        Deployment pending = deploymentService.createDeployment(project.id(), bob.id(), 11, "cafebabe");

        Deployment rejected = deploymentService.reject(pending.id(), alice.id());
        assertEquals(DeploymentStatus.REJECTED, rejected.status());
        assertNull(rejected.approvedBy());

        DomainException approveAfterReject = assertThrows(
                DomainException.class,
                () -> deploymentService.approve(pending.id(), alice.id())
        );
        DomainException secondReject = assertThrows(
                DomainException.class,
                () -> deploymentService.reject(pending.id(), alice.id())
        );

        assertEquals(DomainException.Reason.CONFLICT, approveAfterReject.reason());
        assertEquals(DomainException.Reason.CONFLICT, secondReject.reason());
    }

    @Test
    void memberCannotApproveRejectOrDeleteDeployment() {
        Deployment pending = deploymentService.createDeployment(project.id(), bob.id(), 12, "1111111");

        assertEquals(pending, deploymentService.getDeployment(pending.id(), bob.id()));

        DomainException approveEx = assertThrows(
                DomainException.class,
                () -> deploymentService.approve(pending.id(), bob.id())
        );
        DomainException rejectEx = assertThrows(
                DomainException.class,
                () -> deploymentService.reject(pending.id(), bob.id())
        );
        DomainException deleteEx = assertThrows(
                DomainException.class,
                () -> deploymentService.deleteDeployment(pending.id(), bob.id())
        );

        assertEquals(DomainException.Reason.FORBIDDEN, approveEx.reason());
        assertEquals(DomainException.Reason.FORBIDDEN, rejectEx.reason());
        assertEquals(DomainException.Reason.FORBIDDEN, deleteEx.reason());
    }

    @Test
    void nonMemberGetsNotFoundOnAllOperations() {
        Deployment pending = deploymentService.createDeployment(project.id(), bob.id(), 13, "2222222");

        DomainException createEx = assertThrows(
                DomainException.class,
                () -> deploymentService.createDeployment(project.id(), charlie.id(), 14, "3333333")
        );
        DomainException listEx = assertThrows(
                DomainException.class,
                () -> deploymentService.listByProject(project.id(), charlie.id())
        );
        DomainException getEx = assertThrows(
                DomainException.class,
                () -> deploymentService.getDeployment(pending.id(), charlie.id())
        );
        DomainException approveEx = assertThrows(
                DomainException.class,
                () -> deploymentService.approve(pending.id(), charlie.id())
        );
        DomainException rejectEx = assertThrows(
                DomainException.class,
                () -> deploymentService.reject(pending.id(), charlie.id())
        );
        DomainException deleteEx = assertThrows(
                DomainException.class,
                () -> deploymentService.deleteDeployment(pending.id(), charlie.id())
        );
        DomainException missingEx = assertThrows(
                DomainException.class,
                () -> deploymentService.getDeployment(UUID.randomUUID(), alice.id())
        );

        assertEquals(DomainException.Reason.NOT_FOUND, createEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, listEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, getEx.reason());
        assertEquals("Deployment not found", getEx.getMessage());
        assertEquals(DomainException.Reason.NOT_FOUND, approveEx.reason());
        assertEquals("Deployment not found", approveEx.getMessage());
        assertEquals(DomainException.Reason.NOT_FOUND, rejectEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, deleteEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, missingEx.reason());
    }

    @Test
    void adminCanDeleteDeployment() {
        Deployment deployment = deploymentService.createDeployment(project.id(), alice.id(), 15, "4444444");

        deploymentService.deleteDeployment(deployment.id(), alice.id());

        assertTrue(deploymentService.listByProject(project.id(), alice.id()).isEmpty());
        DomainException getEx = assertThrows(
                DomainException.class,
                () -> deploymentService.getDeployment(deployment.id(), alice.id())
        );
        DomainException secondDelete = assertThrows(
                DomainException.class,
                () -> deploymentService.deleteDeployment(deployment.id(), alice.id())
        );
        assertEquals(DomainException.Reason.NOT_FOUND, getEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, secondDelete.reason());
    }

    @Test
    void createDeploymentRejectsInvalidPrNumberAndCommitSha() {
        assertThrows(IllegalArgumentException.class,
                () -> deploymentService.createDeployment(project.id(), alice.id(), 0, "abcdef1"));
        assertThrows(IllegalArgumentException.class,
                () -> deploymentService.createDeployment(project.id(), alice.id(), -1, "abcdef1"));
        assertThrows(IllegalArgumentException.class,
                () -> deploymentService.createDeployment(project.id(), alice.id(), 1, "abc123"));
        assertThrows(IllegalArgumentException.class,
                () -> deploymentService.createDeployment(project.id(), alice.id(), 1, "zzzzzzz"));
        assertThrows(IllegalArgumentException.class,
                () -> deploymentService.createDeployment(project.id(), alice.id(), 1, "a".repeat(41)));
    }

    @Test
    void databaseCheckConstraintRejectsNonPositivePrNumber() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        DeploymentEntity invalid = new DeploymentEntity(
                UUID.randomUUID(),
                project.id(),
                0,
                "abcdef1",
                DeploymentStatus.QUEUED,
                alice.id(),
                alice.id(),
                null,
                null,
                now
        );

        assertThrows(DataIntegrityViolationException.class, () -> deploymentRepository.saveAndFlush(invalid));
    }
}
