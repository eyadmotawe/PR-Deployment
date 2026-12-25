package com.prdeploy.organization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.DomainException;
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
class OrganizationServiceTest {

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private UserService userService;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private OrganizationRepository organizationRepository;

    private User alice;
    private User bob;
    private User charlie;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
        alice = userService.registerUser(1L, "alice", "Alice", "https://avatars.githubusercontent.com/u/1");
        bob = userService.registerUser(2L, "bob", "Bob", "https://avatars.githubusercontent.com/u/2");
        charlie = userService.registerUser(3L, "charlie", "Charlie", "https://avatars.githubusercontent.com/u/3");
    }

    @Test
    void createOrganizationAddsCreatorAsAdminAndNormalizesInput() {
        Organization org = organizationService.createOrganization(alice, "  Acme Corp  ", " Acme-Corp ");

        assertNotNull(org.id());
        assertNotNull(org.createdAt());
        assertEquals("Acme Corp", org.name());
        assertEquals("acme-corp", org.slug());
        assertEquals(List.of(org), organizationService.listForUser(alice.id()));
        assertTrue(organizationService.listForUser(bob.id()).isEmpty());

        OrganizationService.OrganizationDetail detail = organizationService.getOrganization(org.id(), alice.id());
        assertEquals(OrgRole.ADMIN, detail.myRole());
        assertEquals(1, detail.members().size());
        assertEquals(alice.id(), detail.members().getFirst().userId());
        assertEquals(OrgRole.ADMIN, detail.members().getFirst().role());
    }

    @Test
    void createOrganizationRejectsDuplicateSlug() {
        organizationService.createOrganization(alice, "Acme", "acme");

        DomainException ex = assertThrows(
                DomainException.class,
                () -> organizationService.createOrganization(bob, "Another Acme", "ACME")
        );
        assertEquals(DomainException.Reason.CONFLICT, ex.reason());
    }

    @Test
    void nonMemberGetsNotFoundOnReadAndAdminOperations() {
        Organization org = organizationService.createOrganization(alice, "Acme", "acme");

        DomainException readEx = assertThrows(
                DomainException.class,
                () -> organizationService.getOrganization(org.id(), bob.id())
        );
        DomainException addEx = assertThrows(
                DomainException.class,
                () -> organizationService.addMember(org.id(), bob.id(), "charlie", OrgRole.MEMBER)
        );
        DomainException updateEx = assertThrows(
                DomainException.class,
                () -> organizationService.updateMemberRole(org.id(), bob.id(), alice.id(), OrgRole.MEMBER)
        );
        DomainException removeEx = assertThrows(
                DomainException.class,
                () -> organizationService.removeMember(org.id(), bob.id(), alice.id())
        );
        DomainException missingOrgEx = assertThrows(
                DomainException.class,
                () -> organizationService.getOrganization(UUID.randomUUID(), alice.id())
        );

        assertEquals(DomainException.Reason.NOT_FOUND, readEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, addEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, updateEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, removeEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, missingOrgEx.reason());
    }

    @Test
    void memberCanReadOrgButGetsForbiddenOnAdminOperations() {
        Organization org = organizationService.createOrganization(alice, "Acme", "acme");
        organizationService.addMember(org.id(), alice.id(), "bob", OrgRole.MEMBER);

        OrganizationService.OrganizationDetail detail = organizationService.getOrganization(org.id(), bob.id());
        assertEquals(OrgRole.MEMBER, detail.myRole());
        assertEquals(2, detail.members().size());
        assertEquals(List.of(org), organizationService.listForUser(bob.id()));

        DomainException addEx = assertThrows(
                DomainException.class,
                () -> organizationService.addMember(org.id(), bob.id(), "charlie", OrgRole.MEMBER)
        );
        DomainException updateEx = assertThrows(
                DomainException.class,
                () -> organizationService.updateMemberRole(org.id(), bob.id(), alice.id(), OrgRole.MEMBER)
        );
        DomainException removeEx = assertThrows(
                DomainException.class,
                () -> organizationService.removeMember(org.id(), bob.id(), alice.id())
        );

        assertEquals(DomainException.Reason.FORBIDDEN, addEx.reason());
        assertEquals(DomainException.Reason.FORBIDDEN, updateEx.reason());
        assertEquals(DomainException.Reason.FORBIDDEN, removeEx.reason());
    }

    @Test
    void addMemberRejectsUnknownUserAndDuplicateMember() {
        Organization org = organizationService.createOrganization(alice, "Acme", "acme");
        organizationService.addMember(org.id(), alice.id(), "bob", OrgRole.MEMBER);

        DomainException unknownEx = assertThrows(
                DomainException.class,
                () -> organizationService.addMember(org.id(), alice.id(), "nobody", OrgRole.MEMBER)
        );
        DomainException duplicateEx = assertThrows(
                DomainException.class,
                () -> organizationService.addMember(org.id(), alice.id(), "BOB", OrgRole.ADMIN)
        );

        assertEquals(DomainException.Reason.NOT_FOUND, unknownEx.reason());
        assertEquals(DomainException.Reason.CONFLICT, duplicateEx.reason());
    }

    @Test
    void cannotDemoteOrRemoveLastAdmin() {
        Organization org = organizationService.createOrganization(alice, "Acme", "acme");
        OrganizationService.MemberView originalAlice =
                organizationService.getOrganization(org.id(), alice.id()).members().getFirst();

        DomainException demoteEx = assertThrows(
                DomainException.class,
                () -> organizationService.updateMemberRole(org.id(), alice.id(), alice.id(), OrgRole.MEMBER)
        );
        DomainException removeEx = assertThrows(
                DomainException.class,
                () -> organizationService.removeMember(org.id(), alice.id(), alice.id())
        );

        assertEquals(DomainException.Reason.CONFLICT, demoteEx.reason());
        assertEquals(DomainException.Reason.CONFLICT, removeEx.reason());

        OrganizationService.MemberView unchanged =
                organizationService.updateMemberRole(org.id(), alice.id(), alice.id(), OrgRole.ADMIN);
        assertEquals(OrgRole.ADMIN, unchanged.role());
        assertEquals(originalAlice.joinedAt(), unchanged.joinedAt());
    }

    @Test
    void canDemoteAndRemoveAdminWhenAnotherAdminExists() {
        Organization org = organizationService.createOrganization(alice, "Acme", "acme");
        organizationService.addMember(org.id(), alice.id(), "bob", OrgRole.MEMBER);

        OrganizationService.MemberView promotedBob =
                organizationService.updateMemberRole(org.id(), alice.id(), bob.id(), OrgRole.ADMIN);
        assertEquals(OrgRole.ADMIN, promotedBob.role());

        OrganizationService.MemberView demotedAlice =
                organizationService.updateMemberRole(org.id(), alice.id(), alice.id(), OrgRole.MEMBER);
        assertEquals(OrgRole.MEMBER, demotedAlice.role());

        organizationService.removeMember(org.id(), bob.id(), alice.id());

        assertTrue(organizationService.listForUser(alice.id()).isEmpty());
        DomainException ex = assertThrows(
                DomainException.class,
                () -> organizationService.getOrganization(org.id(), alice.id())
        );
        assertEquals(DomainException.Reason.NOT_FOUND, ex.reason());
    }

    @Test
    void updateAndRemoveRejectNonMemberTarget() {
        Organization org = organizationService.createOrganization(alice, "Acme", "acme");

        DomainException updateEx = assertThrows(
                DomainException.class,
                () -> organizationService.updateMemberRole(org.id(), alice.id(), charlie.id(), OrgRole.ADMIN)
        );
        DomainException removeEx = assertThrows(
                DomainException.class,
                () -> organizationService.removeMember(org.id(), alice.id(), charlie.id())
        );

        assertEquals(DomainException.Reason.NOT_FOUND, updateEx.reason());
        assertEquals(DomainException.Reason.NOT_FOUND, removeEx.reason());
    }

    @Test
    void databaseUniqueConstraintRejectsDuplicateSlug() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        organizationRepository.saveAndFlush(new OrganizationEntity(UUID.randomUUID(), "Acme 1", "acme-db", now));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> organizationRepository.saveAndFlush(
                        new OrganizationEntity(UUID.randomUUID(), "Acme 2", "acme-db", now)
                )
        );
    }
}
