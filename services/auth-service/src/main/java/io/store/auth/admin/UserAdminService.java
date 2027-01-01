package io.store.auth.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.auth.token.RefreshTokenRepository;
import io.store.auth.user.AccountStatus;
import io.store.auth.user.LockNotAllowedException;
import io.store.auth.user.Role;
import io.store.auth.user.User;
import io.store.auth.user.UserNotFoundException;
import io.store.auth.user.UserRepository;

/** What an admin may do with other accounts (ADR-0010): list them, lock them, unlock them. */
@Service
public class UserAdminService {

    static final int MAX_PAGE_SIZE = 100;

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final Clock clock;

    public UserAdminService(UserRepository users, RefreshTokenRepository refreshTokens, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.clock = clock;
    }

    /** Newest first. A null role or status means "any". The page size is capped so one call cannot dump the table. */
    @Transactional(readOnly = true)
    public Page<User> list(Role role, AccountStatus status, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        return users.search(role, status, PageRequest.of(Math.max(page, 0), safeSize, sort));
    }

    /**
     * Locks an account and revokes its refresh tokens in one transaction. Repeating it changes nothing.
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
        target.setStatus(AccountStatus.LOCKED);
        users.saveAndFlush(target);
        refreshTokens.revokeAllForUser(target.getId(), Instant.now(clock));
        return target;
    }

    @Transactional
    public User unlock(UUID targetId) {
        User target = users.findById(targetId).orElseThrow(UserNotFoundException::new);
        target.setStatus(AccountStatus.ACTIVE);
        return users.saveAndFlush(target);
    }
}
