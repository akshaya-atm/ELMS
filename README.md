# Employee Leave Management System (ELMS)

A leave management system where employees apply for leave, check balances and ask policy questions **in chat**, through an AI assistant backed by Spring AI. The same leave tools are also exposed over the **Model Context Protocol (MCP)**, so external AI clients can use them, with identity always taken from the server-side JWT, never from the model.

<p align="center">
  <img src="presentation-deck/assets/architecture.svg" alt="ELMS architecture" width="800"/>
</p>

## ✨ Features

- **Chat-based leave:** apply for leave, check balances and list requests in plain language. The assistant resolves words like "next Monday" to real dates before calling a tool.
- **Policy Q&A with RAG:** questions about the leave policy are answered from the company policy document, indexed in PostgreSQL with `pgvector`.
- **Manager approvals:** managers see their team's pending requests and approve or reject them, in the dashboard or through chat.
- **Multi-stage approval rules:**
  - Casual leave (up to 2 working days) is approved automatically.
  - Annual leave over 5 days and unpaid leave over 3 days need the direct manager and then a second-level manager.
  - Everything else needs the direct manager.
- **Medical certificates:** sick leave of 3 or more working days asks for a certificate (PDF, PNG or JPEG, max 1 MB), and the assistant reminds the employee to upload it.
- **Correct day counting:** weekends and company holidays are excluded, and a request spanning two years is charged to each year's balance.
- **Balance protection:** balances are reserved on apply and settled on approval or rejection. Database row locks serialize submissions and decisions to protect balances and prevent overlapping requests.
- **MCP server:** the same 9 tools are available at `/mcp` to clients that support Streamable HTTP with a custom bearer token.

## 🛠️ Tech Stack

| Area | Technology |
| :--- | :--- |
| Backend | Java 25, Spring Boot 4.1, Spring Security (OAuth2 resource server, JWT) |
| AI | Spring AI 2.0, Google Gemini (chat and tool calling), Ollama `nomic-embed-text` (embeddings) |
| MCP | Spring AI MCP server, Streamable HTTP transport |
| Data | PostgreSQL 17 with `pgvector`, Flyway migrations, Spring Data JPA |
| Frontend | Vanilla HTML, CSS and JavaScript (ES modules, no build step) |

## 🧠 How It Works

### One tool layer, two clients

Every leave action is a Spring AI `@Tool` method. The in-app assistant and external MCP clients call the **same** methods, so the business rules exist once.

The employee ID is never a tool argument. For in-app chat it comes from the logged-in user's JWT. For MCP it comes from the authenticated request. The model can't act as another employee by changing an argument.

| Tool | Who | What it does |
| :--- | :--- | :--- |
| `get_employee_profile` | Everyone | Profile, department and reporting manager |
| `get_leave_balances` | Everyone | Annual, casual and sick balances for a year |
| `list_my_leave_requests` | Everyone | Own requests with status and certificate state |
| `apply_leave` | Everyone | Submits a leave request |
| `prepare_medical_certificate_upload` | Everyone | Checks upload eligibility; the dashboard can then open a file picker |
| `search_company_leave_policy` | Everyone | Retrieves relevant passages from the leave policy |
| `list_pending_team_leave_requests` | Managers | Team requests waiting for this manager |
| `approve_leave_request` | Managers | Approves the current stage of a request |
| `reject_leave_request` | Managers | Rejects a request and releases the reserved days |

In the in-app chat, manager tools are only offered to managers. Over MCP they're listed for everyone, but the service still checks that the caller is the assigned approver for that stage.

### Applying for leave

```mermaid
sequenceDiagram
    actor Employee
    participant AI as Spring AI assistant
    participant Tool as apply_leave
    participant DB as PostgreSQL

    Employee->>AI: "Apply for annual leave on 2026-12-07 and 2026-12-08"
    AI->>Tool: apply_leave(ANNUAL, 2026-12-07, 2026-12-08)
    activate Tool
    Tool->>DB: Lock employee row (PESSIMISTIC_WRITE)
    Tool->>DB: Check for overlapping active requests
    Tool->>DB: Lock balance row, check available days
    Tool->>DB: Move 2 days from available to reserved
    Tool->>DB: Create request (PENDING) and approval stages
    Tool-->>AI: Request ID and status
    deactivate Tool
    AI-->>Employee: "Your leave is submitted and pending manager approval."
```

Available days = entitled + carried forward − used − reserved. On final approval the reserved days become used days. On rejection they're released.

### Database

```mermaid
erDiagram
    DEPARTMENTS ||--o{ EMPLOYEES : "has"
    EMPLOYEES ||--o{ EMPLOYEES : "manages"
    EMPLOYEES ||--o{ LEAVE_BALANCES : "has"
    EMPLOYEES ||--o{ LEAVE_REQUESTS : "submits"
    LEAVE_REQUESTS ||--o{ LEAVE_APPROVALS : "goes through"
    LEAVE_REQUESTS ||--o{ LEAVE_ATTACHMENTS : "has"

    EMPLOYEES {
        bigint id PK
        string employee_id "login ID, e.g. EMP001"
        bigint manager_id FK
    }
    LEAVE_BALANCES {
        bigint employee_ref_id FK
        string leave_type "ANNUAL, CASUAL, SICK"
        int balance_year
        int entitled_days
        int carried_forward_days
        int used_days
        int reserved_days
    }
    LEAVE_REQUESTS {
        bigint id PK
        string leave_type "ANNUAL, CASUAL, SICK, UNPAID"
        date start_date
        date end_date
        int working_days
        string status "PENDING, APPROVED, REJECTED"
    }
    LEAVE_APPROVALS {
        bigint leave_request_id FK
        bigint approver_ref_id FK
        int sequence_no
        string status
    }
```

Company holidays, refresh tokens and the `pgvector` store are separate tables. All schema changes are Flyway migrations in `ELMS-Backend/src/main/resources/db/migration`.

## 🚀 Getting Started

### Prerequisites

- Java 25
- Docker (for PostgreSQL with `pgvector`)
- [Ollama](https://ollama.com/download) for local embeddings
- A Google Gemini API key

### 1. Configure

```bash
cd ELMS-Backend
cp .env.example .env
```

Fill in `.env` using the example below. Generate the JWT secret with `openssl rand -base64 32` and paste the result as its value.

```env
POSTGRES_DB=elms
POSTGRES_USER=elms_user
POSTGRES_PASSWORD=elms_password
JWT_SECRET=<paste the generated base64 secret>
API_KEY=<your Gemini API key>
```

### 2. Start the database

```bash
docker compose up -d
```

### 3. Start Ollama

Install and start Ollama from the [official download page](https://ollama.com/download), then pull the embedding model:

```bash
ollama pull nomic-embed-text
curl http://localhost:11434/api/tags
```

The `curl` command should return a model list that includes `nomic-embed-text`. Keep Ollama running while using the backend. On Linux, run `ollama serve` in a separate terminal if the server is not already running.

### 4. Run the backend

Spring Boot doesn't read `.env` files by itself, so load it into the shell first:

```bash
set -a; source .env; set +a
./mvnw spring-boot:run
```

The API starts on `http://127.0.0.1:8080`. On first start, Flyway creates the schema and demo data, and the leave policy is indexed for RAG.

### 5. Run the frontend

The backend only accepts browser requests from `http://127.0.0.1:5500`. In a separate terminal, from the repository root, serve `ELMS-Frontend` on that address using VS Code **Live Server** or:

```bash
cd ELMS-Frontend
python3 -m http.server 5500 --bind 127.0.0.1
```

Open **http://127.0.0.1:5500**. Use `127.0.0.1`, not `localhost`.

### Demo logins

| Employee ID | Name | Role | Reports to |
| :--- | :--- | :--- | :--- |
| `EMP001` | Anita Sharma | Director | — |
| `EMP002` | Priya Nair | Engineering Manager | EMP001 |
| `EMP003` | Kavya Menon | HR Manager | EMP001 |
| `EMP004` | Arun Kumar | Software Engineer | EMP002 |
| `EMP005` | Meena Rao | Software Engineer | EMP002 |

All demo accounts use the password **`Demo@1234`**. Log in as `EMP004` to apply for leave, then as `EMP002` to approve it.

### Run the backend tests

From the repository root, configure `ELMS-Backend/.env` as above, then run:

```bash
cd ELMS-Backend
set -a; source .env; set +a
docker compose up -d
./mvnw test
```

The application-context test uses a mock vector store, so Ollama is not needed for the test suite. A non-empty placeholder `API_KEY` is enough for tests; using the chat assistant requires a real Gemini key. Running the backend itself still requires Ollama with `nomic-embed-text` installed.

With Node.js 22 or newer installed, run the frontend refresh-coordination test from the repository root:

```bash
node --test ELMS-Frontend/tests/auth-service.test.mjs
```

## 🔌 Connecting an MCP Client

With the backend running, choose **Streamable HTTP** in your MCP client and enter `http://127.0.0.1:8080/mcp` as the server URL. In a terminal, log in and save the refresh cookie in a private temporary file.

```bash
cookie_jar=$(mktemp)
curl -sS -c "$cookie_jar" -X POST http://127.0.0.1:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"employeeId":"EMP004","password":"Demo@1234"}'
```

Copy the returned `accessToken` into the client’s bearer-token field, or set the header `Authorization: Bearer <accessToken>`. Connect and list the available tools.

The access token lasts **15 minutes**. The ELMS dashboard refreshes it automatically after a `401`. For an MCP client configured with a pasted token, run this command in the same terminal when the token expires:

```bash
curl -sS -b "$cookie_jar" -c "$cookie_jar" -X POST http://127.0.0.1:8080/api/auth/refresh
```

Paste the new `accessToken` into the client and reconnect. The command sends the current refresh cookie and saves its replacement in the same file. Run one refresh at a time. Seven days after the original login, log in again.

## 📡 REST API

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/auth/login` | Log in; returns an access token and sets a refresh-token cookie |
| `POST` | `/api/auth/refresh` | New access token from the refresh cookie (rotated on use) |
| `POST` | `/api/auth/logout` | Revokes the refresh token |
| `GET` | `/api/employees/me` | Current employee's profile |
| `GET` | `/api/leave-balances/me` | Current employee's balances |
| `GET` | `/api/leave-requests/me` | Current employee's requests |
| `GET` | `/api/leave-requests/team/pending` | Requests waiting for this manager |
| `POST` | `/api/leave-requests/{id}/approve` | Approve the current stage |
| `POST` | `/api/leave-requests/{id}/reject` | Reject a request |
| `POST` | `/api/leave-requests/{id}/medical-certificate` | Upload a medical certificate |
| `GET` | `/api/leave-requests/{id}/medical-certificate` | Download the certificate |
| `POST` | `/api/assistant/messages` | Send a message to the AI assistant |

Each successful refresh replaces the refresh cookie and invalidates the previous token. Replacement tokens keep the original seven-day session expiry; after that, the employee logs in again.


## 📁 Project Structure

```text
ELMS/
├── ELMS-Backend/        Spring Boot API, AI assistant, MCP server, Flyway migrations
│   ├── src/main/java/com/akshaya/elmsbackend/
│   │   ├── agent/       AI assistant service and chat endpoint
│   │   ├── auth/        Login, JWT and refresh-token rotation
│   │   ├── config/      Security, CORS, MCP transport and tool registration
│   │   ├── employee/    Employee profile
│   │   ├── leave/       Apply, approve/reject, balances, medical certificates
│   │   ├── rag/         Policy indexing and retrieval (pgvector)
│   │   └── tool/        @Tool methods shared by chat and MCP
│   └── src/main/resources/
│       ├── db/migration/   Flyway SQL migrations and demo data
│       └── policy/         Leave policy used for RAG
├── ELMS-Frontend/       Dashboard and chat UI (vanilla JS)
└── presentation-deck/   Interactive technical presentation (open index.html)
```
