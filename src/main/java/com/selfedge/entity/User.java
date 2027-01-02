package com.selfedge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(
        name = "users",
        uniqueConstraints = @UniqueConstraint(name = "uk_users_email", columnNames = "email")
)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private UserRole role = UserRole.USER;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "terms_accepted_at", nullable = false, updatable = false)
    private Instant termsAcceptedAt;

    @Column(name = "terms_version", nullable = false, length = 32, updatable = false)
    private String termsVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    public User(
            String firstName,
            String lastName,
            String email,
            String passwordHash,
            UserRole role,
            Instant termsAcceptedAt,
            String termsVersion
    ) {
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = normalizeEmail(email);
        this.passwordHash = passwordHash;
        this.role = role != null ? role : UserRole.USER;
        this.enabled = true;
        this.termsAcceptedAt = termsAcceptedAt;
        this.termsVersion = termsVersion;
    }

    public static String normalizeEmail(String rawEmail) {
        return rawEmail == null ? null : rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.email = normalizeEmail(this.email);
        if (this.role == null) {
            this.role = UserRole.USER;
        }
        if (this.termsAcceptedAt == null) {
            this.termsAcceptedAt = now;
        }
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.email = normalizeEmail(this.email);
        this.updatedAt = Instant.now();
    }

    public void updateProfile(String firstName, String lastName) {
        if (firstName == null || firstName.isBlank()) {
            throw new IllegalArgumentException("firstName must not be blank.");
        }
        if (lastName == null || lastName.isBlank()) {
            throw new IllegalArgumentException("lastName must not be blank.");
        }
        String trimmedFirst = firstName.trim();
        String trimmedLast = lastName.trim();
        if (trimmedFirst.length() > 100) {
            throw new IllegalArgumentException("firstName must not exceed 100 characters.");
        }
        if (trimmedLast.length() > 100) {
            throw new IllegalArgumentException("lastName must not exceed 100 characters.");
        }
        this.firstName = trimmedFirst;
        this.lastName = trimmedLast;
    }

    public void changePassword(String encodedPasswordHash) {
        if (encodedPasswordHash == null || encodedPasswordHash.isBlank()) {
            throw new IllegalArgumentException("passwordHash must not be blank.");
        }
        this.passwordHash = encodedPasswordHash;
    }

    public UUID getId() {
        return id;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public UserRole getRole() {
        return role;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getTermsAcceptedAt() {
        return termsAcceptedAt;
    }

    public String getTermsVersion() {
        return termsVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
