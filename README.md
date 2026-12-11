# Reusable Enterprise Spring Boot Base

A production-ready **Modular Monolith Spring Boot 4.0 + Java 17** backend starter engineered to serve both **React/Vite REST clients** (stateless JWT + refresh token rotation) and a **Server-Side Thymeleaf Admin Portal** (stateful session + CSRF protection).

Although currently initialized inside `hotel-management`, the entire base (`common`, `config`, `security`, `modules/auth`, `modules/user`, `modules/role`, `web/admin`) is **100% domain-agnostic** and designed to be cloned and reused across projects such as:

- Hotel Management Systems
- POS / Sales & Inventory Systems
- School / LMS Platforms
- HRM & Payroll Systems
- Appointment & Booking Systems
- E-Commerce Platforms

---

## 1. Environment Requirements

- **OS:** Windows 10/11, Linux, or macOS
- **JDK:** Java 17 LTS (`java -version` -> `17.x`)
- **Build Tool:** Included Maven Wrapper (`mvnw.cmd` / `./mvnw`) — no global Maven installation required
- **Database:** MySQL 8.0+ (e.g., via Laragon on `localhost:3306`)
- **Tests:** Self-contained in-memory H2 (MySQL compatibility mode) — tests do **not** require or touch your local MySQL database

---

## 2. Quick Start on Windows (Laragon + MySQL)

### Step 1: Ensure MySQL is running & create the database

Start MySQL in Laragon and create an empty UTF-8 database if it does not exist yet:

```sql
CREATE DATABASE IF NOT EXISTS hotel_management
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;
```

### Step 2: Configure Environment Variables (`.env`)

Copy `.env.example` to `backend/.env` and customize values:

```powershell
Copy-Item backend\.env.example backend\.env
```

Key variables in `backend/.env`:

```properties
SPRING_PROFILES_ACTIVE=dev
SERVER_PORT=8080
APP_NAME=Hotel Management System

DB_HOST=localhost
DB_PORT=3306
DB_NAME=hotel_management
DB_USERNAME=root
DB_PASSWORD=

# Minimum 32-character secret for HS256 JWT signing
JWT_SIGNING_KEY=replace-with-at-least-32-character-random-secret-key-for-hmac-sha256

# Optional: Seed initial ADMIN account in 'dev' profile ONLY
APP_SEED_ADMIN_ENABLED=true
ADMIN_SEED_EMAIL=admin@example.com
ADMIN_SEED_PASSWORD=ChangeMe123!
ADMIN_SEED_FULL_NAME=System Administrator

# Allowed React/Vite frontend origins
CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
```

> **Note:** Never commit `.env` to Git. In `dev` profile, if `JWT_SIGNING_KEY` is omitted, an ephemeral 256-bit key is generated in memory for that run. In `prod` profile, `JWT_SIGNING_KEY` (>= 32 bytes) is strictly mandatory at startup.

### Step 3: Run the Backend

```powershell
cd C:\laragon\www\hotel-management\backend
.\mvnw.cmd spring-boot:run
```

Flyway automatically executes `src/main/resources/db/migration/V1__init_base_schema.sql` on first startup, creating `roles`, `users`, `user_roles`, and `refresh_tokens` and seeding the default `ADMIN` and `USER` roles.

---

## 3. Key URLs

| Interface | URL | Auth Mechanism |
| :--- | :--- | :--- |
| **Root Redirect** | `http://localhost:8080/` | Redirects to `/admin` |
| **Admin Sign In** | `http://localhost:8080/admin/login` | Session + Form Login + CSRF (`ADMIN` role) |
| **Admin Dashboard** | `http://localhost:8080/admin` | Session (`ADMIN` role) |
| **Admin Users** | `http://localhost:8080/admin/users` | Session (`ADMIN` role) |
| **Admin Roles** | `http://localhost:8080/admin/roles` | Session (`ADMIN` role) |
| **Swagger UI** | `http://localhost:8080/swagger-ui.html` | Public in `dev`, disabled in `prod` |
| **OpenAPI JSON** | `http://localhost:8080/v3/api-docs` | Public in `dev`, disabled in `prod` |
| **Health Check** | `http://localhost:8080/actuator/health` | Public liveness/readiness probe |
| **REST Auth API** | `http://localhost:8080/api/v1/auth/**` | Stateless Bearer JWT |
| **REST User API** | `http://localhost:8080/api/v1/users/**` | Stateless Bearer JWT (`ADMIN` role) |

---

## 4. Essential Maven Wrapper Commands

Run from `C:\laragon\www\hotel-management\backend`:

```powershell
# Compile main & test sources
.\mvnw.cmd test-compile

# Run full unit & integration test suite (uses isolated H2 in-memory DB)
.\mvnw.cmd test

# Start application in development mode
.\mvnw.cmd spring-boot:run

# Build executable production JAR (runs tests)
.\mvnw.cmd clean package

# Run packaged JAR in production profile
java -jar target\hotelmanagement-0.0.1-SNAPSHOT.jar --spring.profiles.active=prod
```

---

## 5. Documentation Index

- **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** — Modular Monolith structure, layer boundaries, pagination, auditing, and rules for adding new CRUD business modules.
- **[docs/API_GUIDE.md](docs/API_GUIDE.md)** — REST API conventions, `ApiResponse<T>`, RFC 9457 `ProblemDetail` errors, pagination/sorting parameters, and curl/JSON examples.
- **[docs/SECURITY.md](docs/SECURITY.md)** — Dual `SecurityFilterChain` design, JWT signing, SHA-256 Refresh Token rotation & reuse detection, Admin CSRF/Session security, and RBAC rules.
- **[docs/REUSE_GUIDE.md](docs/REUSE_GUIDE.md)** — Step-by-step checklist to clone this base and adapt it for any new domain project in minutes.
