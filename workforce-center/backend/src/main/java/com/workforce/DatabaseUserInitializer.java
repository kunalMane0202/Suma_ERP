package com.workforce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DatabaseUserInitializer implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final String username;
    private final String password;

    public DatabaseUserInitializer(JdbcTemplate jdbc, PasswordEncoder passwordEncoder,
                                   @Value("${workforce.admin.username}") String username,
                                   @Value("${workforce.admin.password}") String password) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.username = username;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Integer existing = jdbc.queryForObject("select count(*) from app_users where lower(username) = lower(?)",
                Integer.class, username);
        if (existing != null && existing > 0) return;
        if (password == null || password.length() < 12) {
            throw new IllegalStateException("ADMIN_PASSWORD must be set to at least 12 characters");
        }
        jdbc.update("""
                insert into app_users (username, password_hash, role)
                values (?, ?, 'ADMIN')
                """, username, passwordEncoder.encode(password));
    }
}
