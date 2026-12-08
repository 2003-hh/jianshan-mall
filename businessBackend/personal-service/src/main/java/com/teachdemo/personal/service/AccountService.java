package com.teachdemo.personal.service;

import com.teachdemo.personal.dto.auth.Credentials;
import com.teachdemo.personal.dto.auth.UserSummary;
import com.teachdemo.personal.entity.UserAccount;
import com.teachdemo.personal.repository.UserAccountRepository;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final UserAccountRepository accounts;
    private final PasswordEncoder passwords;

    public AccountService(UserAccountRepository accounts, PasswordEncoder passwords) {
        this.accounts = accounts;
        this.passwords = passwords;
    }

    @Transactional
    public UserSummary register(Credentials credentials) {
        if (!fitsBcrypt(credentials.password())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "密码不能超过 72 个 UTF-8 字节");
        }
        String userId = "MALL-" + UUID.randomUUID();
        String username = credentials.username();
        String hash = passwords.encode(credentials.password());
        try {
            accounts.insertAccount(userId, username, hash);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(HttpStatus.CONFLICT, "USERNAME_TAKEN", "用户名已被使用");
        }
        accounts.insertProfile(userId, username);
        return new UserSummary(userId, username, username, "CUSTOMER");
    }

    public UserSummary login(Credentials credentials) {
        UserAccount account = accounts.findByUsername(credentials.username());
        if (account == null || !account.active() || !fitsBcrypt(credentials.password())
            || !passwords.matches(credentials.password(), account.passwordHash())) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码不正确，或账号已停用");
        }
        return summary(account);
    }

    public UserSummary currentUser(String userId) {
        UserAccount account = accounts.findByUserId(userId);
        if (account == null || !account.active()) {
            throw BusinessException.unauthorized();
        }
        return summary(account);
    }

    private static UserSummary summary(UserAccount account) {
        return new UserSummary(account.userId(), account.username(), account.nickname(), account.roleCode());
    }

    private static boolean fitsBcrypt(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
