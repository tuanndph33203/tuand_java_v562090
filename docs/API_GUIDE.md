# REST API Guide

## 1. Response Conventions

### 1.1. Standard Success Envelope (`ApiResponse<T>`)

All successful REST endpoints return `application/json` wrapped in `ApiResponse<T>`:

```json
{
  "success": true,
  "message": "Login successful",
  "data": { ... },
  "timestamp": "2026-11-02T12:00:00Z"
}
```

HTTP status codes follow REST semantics:
- `200 OK` — Successful read, login, refresh, logout, update, or status change
- `201 Created` — Successful resource creation (`POST /api/v1/auth/register`, `POST /api/v1/users`)

### 1.2. Paginated Payload (`PageResponse<T>`)

```json
{
  "success": true,
  "message": "Users retrieved successfully",
  "data": {
    "items": [
      {
        "id": 1,
        "fullName": "System Administrator",
        "email": "admin@example.com",
        "status": "ACTIVE",
        "roles": ["ADMIN", "USER"],
        "createdAt": "2026-11-02T12:00:00Z",
        "updatedAt": "2026-11-02T12:00:00Z"
      }
    ],
    "page": 0,
    "size": 10,
    "totalElements": 1,
    "totalPages": 1,
    "first": true,
    "last": true,
    "hasNext": false,
    "hasPrevious": false
  },
  "timestamp": "2026-11-02T12:00:00Z"
}
```

### 1.3. Standard Error Format (RFC 9457 `ProblemDetail`)

All API errors return `application/problem+json` without exposing stack traces, SQL queries, or internal secrets:

```json
{
  "type": "about:blank",
  "title": "Validation Failed",
  "status": 400,
  "detail": "One or more request fields failed validation",
  "instance": "/api/v1/auth/register",
  "errorCode": "VALIDATION_ERROR",
  "timestamp": "2026-11-02T12:00:00Z",
  "correlationId": "8f14e45f-ceea-467a-9a38-7b5f3d12c901",
  "errors": {
    "email": "Email must be a valid email address",
    "password": "Password must be 8-72 characters and contain at least one letter and one number"
  }
}
```

Every response also includes the `X-Correlation-Id` HTTP header for request tracing.

---

## 2. Authentication Endpoints (`/api/v1/auth`)

| Method | Endpoint | Auth | Status | Description |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/register` | Public | `201` | Register standard `USER` account & issue token pair |
| `POST` | `/api/v1/auth/login` | Public | `200` | Authenticate email + password & issue token pair |
| `POST` | `/api/v1/auth/refresh` | Public | `200` | Rotate refresh token & issue new access + refresh tokens |
| `POST` | `/api/v1/auth/logout` | Public | `200` | Revoke refresh token session |
| `GET` | `/api/v1/auth/me` | Bearer JWT | `200` | Get current authenticated user profile |
| `PUT` | `/api/v1/auth/change-password` | Bearer JWT | `200` | Change password & revoke existing refresh tokens |

### Example: Register (`POST /api/v1/auth/register`)

```json
{
  "fullName": "Nguyen Van A",
  "email": "customer@example.com",
  "password": "Welcome123"
}
```

### Example: Refresh Token Rotation (`POST /api/v1/auth/refresh`)

```json
{
  "refreshToken": "<opaque-refresh-token>"
}
```

> **Important for React/Axios Interceptors:** Each refresh call rotates the refresh token. Always overwrite the stored `accessToken` **and** `refreshToken` with the newly returned pair. Replaying an already-rotated refresh token triggers automatic revocation of the entire token family (`401 TOKEN_REVOKED`).

---

## 3. User Management Endpoints (`/api/v1/users` — `ADMIN` Role Required)

| Method | Endpoint | Auth | Status | Description |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/users` | `ADMIN` | `200` | Paginated user list (`page`, `size`, `sort`, `search`, `status`, `role`) |
| `GET` | `/api/v1/users/{id}` | `ADMIN` | `200` | Get user details by ID |
| `POST` | `/api/v1/users` | `ADMIN` | `201` | Create user with custom status & roles |
| `PUT` | `/api/v1/users/{id}` | `ADMIN` | `200` | Update user fullName, email, and roles |
| `PATCH` | `/api/v1/users/{id}/status` | `ADMIN` | `200` | Set user status (`ACTIVE`, `INACTIVE`, `LOCKED`) |

### Query Parameters for `GET /api/v1/users`

- `page` — Zero-based page index (default `0`, must be `>= 0`)
- `size` — Page size (default `10`, allowed `1..100`)
- `sort` — Allowed fields: `id`, `fullName`, `email`, `status`, `createdAt`, `updatedAt` with `,asc` or `,desc` (default `createdAt,desc`)
- `search` — Optional case-insensitive substring filter on `fullName` or `email`
- `status` — Optional `ACTIVE` | `INACTIVE` | `LOCKED`
- `role` — Optional role code filter (e.g., `ADMIN`, `USER`)

---

## 4. Swagger / OpenAPI UI

In `dev` profile, interactive documentation is available at:
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- Click **Authorize** and paste your `accessToken` (without the `Bearer ` prefix) to test protected endpoints interactively.
- In `prod` profile, Swagger UI and `/v3/api-docs` are disabled by default.
