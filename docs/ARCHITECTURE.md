# Backend Architecture Guide

## 1. Architectural Style: Modular Monolith

This backend uses a **Modular Monolith** architecture with strict Separation of Concerns:

- **Single deployable unit** — simple operations, ACID database transactions, zero distributed-systems overhead.
- **Strict module & layer boundaries** — `common`, `config`, and `security` have **zero dependency** on any business domain (e.g., Hotel rooms/bookings).
- **Dual client support** — REST APIs (`/api/v1/**`) for SPA/mobile clients and Thymeleaf views (`/admin/**`) share the exact same `Service` layer without duplicating business rules.

```text
backend/src/main/java/com/example/hotelmanagement/
├── config/                  # AppProperties, SecurityConfig, CorsConfig, OpenApiConfig, JpaAuditingConfig, AdminDataInitializer
├── common/
│   ├── api/                 # ApiResponse<T> standard envelope
│   ├── audit/               # BaseAuditableEntity (createdAt, updatedAt)
│   ├── exception/           # ErrorCode, AppException hierarchy, GlobalExceptionHandler (REST), WebExceptionHandler (MVC)
│   ├── logging/             # CorrelationIdFilter (X-Correlation-Id + SLF4J MDC)
│   ├── pagination/          # PageResponse<T>, PaginationUtils (page/size/sort allowlist validation)
│   ├── util/                # TokenHashUtils, DateTimeFormatBean
│   └── validation/          # @StrongPassword custom Bean Validation constraint
├── security/
│   ├── authentication/      # CustomUserDetails, CustomUserDetailsService
│   ├── authorization/       # SecurityConstants
│   └── jwt/                 # JwtTokenProvider, JwtAuthenticationFilter, RestAuthenticationEntryPoint, RestAccessDeniedHandler
├── modules/
│   ├── role/                # Role entity, RoleRepository, RoleService
│   ├── user/                # User entity, UserStatus, UserRepository, UserSpecifications, DTOs, UserMapper, UserService, UserController
│   └── auth/                # RefreshToken entity/repo, Auth DTOs, AuthService, AuthController
├── web/
│   └── admin/controller/    # Thymeleaf Admin controllers (Home, Auth, Users, Roles, ModelAdvice)
└── HotelmanagementApplication.java
```

Static & view resources (`backend/src/main/resources/`):

```text
resources/
├── db/migration/            # Flyway versioned SQL schema migrations
├── static/admin/assets/     # Compiled Mazer v2.3.1 Bootstrap 5 UI assets (CSS, JS, Iconly/Nunito fonts, ApexCharts)
└── templates/
    ├── admin/               # Mazer master layout, sidebar/header/footer fragments, Auth, Dashboard, Users, Roles
    └── error/               # Custom Mazer 403, 404, and 500 error pages
```

---

## 2. Layer Responsibilities & Coding Rules

1. **Controller (`controller/` or `web/admin/controller/`):**
   - Handles HTTP routing, `@Valid` DTO binding, status codes (`201 Created`, `200 OK`), and delegates immediately to Services.
   - Contains **no** business logic or direct `Repository` calls.
2. **Service (`service/`):**
   - Owns business validation, `@Transactional` boundaries, authorization invariants, and auditing logs.
   - Uses constructor injection (`@RequiredArgsConstructor`).
   - Concrete classes by default; introduce interfaces only when multiple implementations exist (e.g., payment gateways, storage providers).
3. **Repository (`repository/`):**
   - Spring Data JPA interfaces + `JpaSpecificationExecutor` for dynamic filtering.
   - Avoids `FetchType.EAGER`; uses `@EntityGraph` for single-item lookups and `@BatchSize(size = 50)` for paginated collections to eliminate `N+1` queries without triggering in-memory pagination.
4. **Entity & DTO (`entity/`, `dto/`, `mapper/`):**
   - JPA entities extend `BaseAuditableEntity` and are **never** serialized directly in HTTP responses.
   - Request DTOs enforce Jakarta Bean Validation; Response DTOs expose only safe public fields.

---

## 3. Database & Flyway Migration Strategy

- `spring.jpa.hibernate.ddl-auto` is set to `validate` across `dev`, `test`, and `prod`.
- Schema changes are strictly versioned in `src/main/resources/db/migration/`:
  - `V1__init_base_schema.sql` — Base RBAC & Auth tables (`roles`, `users`, `user_roles`, `refresh_tokens`).
  - Future domain migrations use incremental versions: `V2__create_room_tables.sql`, `V3__create_booking_tables.sql`, etc.
- `spring.jpa.open-in-view` is explicitly disabled (`false`) to prevent lazy-loading leaks and connection pool exhaustion.

---

## 4. Rules for Creating a New Business CRUD Module (e.g., `room` or `product`)

To add a new business module cleanly:

1. **Create Flyway Migration:** Add `src/main/resources/db/migration/V2__create_<module>_table.sql` with explicit `PRIMARY KEY`, `FOREIGN KEY`, `UNIQUE` constraints, and query indexes.
2. **Create Module Package:** `modules/<module>/` containing:
   - `entity/` — Extend `BaseAuditableEntity`, use `FetchType.LAZY` on relationships.
   - `repository/` — Extend `JpaRepository` (and `JpaSpecificationExecutor` if searchable).
   - `dto/` — `<Module>Response`, `Create<Module>Request`, `Update<Module>Request` with `@NotBlank`/`@NotNull`/`@Size`.
   - `mapper/` — `<Module>Mapper` converting Entity <-> DTO.
   - `service/` — `<Module>Service` with `@Transactional(readOnly = true)` for reads and `@Transactional` for writes; validate pagination via `PaginationUtils.createPageable(...)` with an explicit `ALLOWED_SORT_FIELDS` set.
   - `controller/` — `<Module>Controller` under `/api/v1/<plural-resource>`, returning `ApiResponse<T>` / `ApiResponse<PageResponse<T>>`, annotated with `@PreAuthorize` as appropriate.
3. **Register Swagger Group (Optional):** Add a `GroupedOpenApi` bean in `OpenApiConfig` for `/api/v1/<plural-resource>/**`.
4. **Add Admin Views (Optional):** Add `Admin<Module>Controller` under `web/admin/controller/` and templates under `templates/admin/<module>/` reusing `admin/layouts/main.html`.
5. **Write Tests:** Add unit tests for Service rules and `@SpringBootTest` + `@AutoConfigureMockMvc` tests for Controller & RBAC enforcement.
