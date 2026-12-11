# Security Architecture Guide

## 1. Dual `SecurityFilterChain` Isolation

The application separates REST API security from Server-Side Admin security in `SecurityConfig`:

1. **`apiSecurityFilterChain` (`@Order(1)`, `/api/**`):**
   - **Stateless:** `SessionCreationPolicy.STATELESS` (never creates `JSESSIONID`).
   - **Authentication:** `Authorization: Bearer <JWT>` verified by `JwtAuthenticationFilter` + `JwtTokenProvider` (HMAC-SHA256 via Nimbus JOSE).
   - **CSRF:** Disabled (stateless header-based authentication is not vulnerable to cookie CSRF).
   - **CORS:** Explicitly configured via `CORS_ALLOWED_ORIGINS` (`CorsConfig`).
   - **Errors:** Custom `RestAuthenticationEntryPoint` (`401`) and `RestAccessDeniedHandler` (`403`) returning RFC 9457 `ProblemDetail` JSON.

2. **`webSecurityFilterChain` (`@Order(2)`, `/admin/**` and web routes):**
   - **Stateful Session:** `SessionCreationPolicy.IF_REQUIRED` with `migrateSession()` session-fixation protection and `HttpOnly` + `SameSite=Lax` cookies (`Secure=true` in `prod`).
   - **Authentication:** Standard Form Login (`/admin/login`) verifying `ROLE_ADMIN`. Non-admin accounts attempting admin login are immediately logged out and denied session creation.
   - **CSRF:** **Strictly enabled** across all Thymeleaf forms (`/admin/login`, `/admin/logout`, user create/edit/status forms).

---

## 2. Password & Token Security

- **Password Hashing:** `BCryptPasswordEncoder` (adaptive salted hashing). Passwords are validated to 8–72 characters (respecting BCrypt's 72-byte input ceiling) with letter + digit requirements (`@StrongPassword`).
- **JWT Signing Key:** Loaded from `JWT_SIGNING_KEY` (or `JWT_SECRET`) environment variable and validated to at least 256 bits (32 bytes). Never hardcoded in source code or YAML files.
- **Refresh Token Hashing & Rotation:**
  - Refresh tokens are cryptographically random 384-bit URL-safe opaque strings (`SecureRandom`).
  - **Plaintext refresh tokens are never stored in MySQL** — only their `SHA-256` hex digest (`token_hash`) is persisted.
  - Every `POST /api/v1/auth/refresh` marks the used token as revoked, records `replaced_by_token_hash`, and issues a new token in the same `family_id`.
  - **Replay / Theft Detection:** If an already-rotated refresh token is replayed, `AuthService` immediately revokes **all** active tokens sharing that `family_id` (`@Transactional(noRollbackFor = AppException.class)`).
- **Immediate Account Deactivation Enforcement:**
  - Setting a user to `INACTIVE` or `LOCKED` revokes all of their active refresh tokens AND causes `JwtAuthenticationFilter` to reject existing unexpired JWT access tokens immediately (`403 ACCOUNT_DISABLED`).

---

## 3. Role-Based Access Control (RBAC) & Privilege Safety

- Default roles seeded by Flyway: `ADMIN`, `USER`. Additional roles (e.g., `MANAGER`, `STAFF`, `RECEPTIONIST`) can be added via a new Flyway migration without altering security infrastructure.
- Public self-registration (`POST /api/v1/auth/register`) strictly assigns `USER` role only; `RegisterRequest` accepts no role field, preventing privilege escalation.
- Administrative endpoints are protected with defense-in-depth: URL matchers in `SecurityConfig` **plus** `@PreAuthorize("hasRole('ADMIN')")` on `UserController`.
- Self-lockout protection prevents an administrator from deactivating their own account or removing their own `ADMIN` role.

---

## 4. Production Hardening Checklist

Before deploying with `SPRING_PROFILES_ACTIVE=prod`:
1. Set a strong random `JWT_SIGNING_KEY` (`openssl rand -base64 48`).
2. Provide restricted MySQL credentials (`DB_USERNAME`, `DB_PASSWORD`) rather than `root`.
3. Set exact frontend domain(s) in `CORS_ALLOWED_ORIGINS` (e.g., `https://app.yourdomain.com`).
4. Serve behind HTTPS/TLS reverse proxy (Nginx / Cloudflare / ALB) so `Secure` session cookies transmit over TLS.
5. Verify `APP_SEED_ADMIN_ENABLED` remains unset/`false` (`AdminDataInitializer` is also restricted to `@Profile("dev")`).
