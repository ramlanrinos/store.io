package io.store.auth.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.auth.audit.AuditAction;
import io.store.auth.audit.AuditLog;
import io.store.auth.token.RefreshTokenRepository;
import io.store.auth.user.AccountStatus;
import io.store.auth.user.CustomerCounts;
import io.store.auth.user.LockNotAllowedException;
import io.store.auth.user.Role;
import io.store.auth.user.User;
import io.store.auth.user.UserNotFoundException;
import io.store.auth.user.UserRepository;

/** What an admin may do with other accounts (ADR-0010): list them, lock them, unlock them. */
@Service
public class UserAdminService {

    static final int MAX_PAGE_SIZE = 100;
    static final Duration RECENT = Duration.ofDays(7);
    private static final String TARGET_TYPE = "USER";

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final Clock clock;
    private final AuditLog audit;

    public UserAdminService(UserRepository users, RefreshTokenRepository refreshTokens, Clock clock, AuditLog audit) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.clock = clock;
        this.audit = audit;
    }

    /** Customer counts for the dashboard (ADR-0010). "Recent" means registered in the last 7 days. */
    @Transactional(readOnly = true)
    public CustomerSummary customerSummary() {
        Instant now = Instant.now(clock);
        CustomerCounts counts = users.customerCounts(now.minus(RECENT));
        return new CustomerSummary(counts.getTotal(), counts.getActive(), counts.getLocked(), counts.getRecent(), now);
    }

    /** What the dashboard shows about customers. */
    public record CustomerSummary(long total, long active, long locked, long registeredLast7Days, Instant generatedAt) {
    }

    /** Newest first. A null role or status means "any". The page size is capped so one call cannot dump the table. */
    @Transactional(readOnly = true)
    public Page<User> list(Role role, AccountStatus status, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        return users.search(role, status, PageRequest.of(Math.max(page, 0), safeSize, sort));
    }

    /**
     * Locks an account and revokes its refresh tokens in one transaction. Repeating it changes nothing (and writes
     * no audit entry). The entry is saved in the same transaction, so the lock and its record stand or fall together.
     * The actor id comes from the verified token. An admin cannot lock themselves or another admin.
     */
    @Transactional
    public User lock(UUID actorId, UUID targetId) {
        User target = users.findById(targetId).orElseThrow(UserNotFoundException::new);
        if (target.getId().equals(actorId)) {
            throw new LockNotAllowedException("You cannot lock your own account.");
        }
        if (target.getRole() == Role.ADMIN) {
            throw new LockNotAllowedException("Admin accounts cannot be locked.");
        }
        if (target.isLocked()) {
            return target;
        }
        target.setStatus(AccountStatus.LOCKED);
        users.saveAndFlush(target);
        refreshTokens.revokeAllForUser(target.getId(), Instant.now(clock));
        audit.record(actorId, AuditAction.USER_LOCKED, TARGET_TYPE, target.getId().toString(),
                "email=" + target.getEmail());
        return target;
    }

    @Transactional
    public User unlock(UUID actorId, UUID targetId) {
        User target = users.findById(targetId).orElseThrow(UserNotFoundException::new);
        if (!target.isLocked()) {
            return target;
        }
        target.setStatus(AccountStatus.ACTIVE);
        users.saveAndFlush(target);
        audit.record(actorId, AuditAction.USER_UNLOCKED, TARGET_TYPE, target.getId().toString(),
                "email=" + target.getEmail());
        return target;
    }
}
