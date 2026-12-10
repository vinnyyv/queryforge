# QueryForge

**Ask questions about a MySQL database in plain language.** A hand-written ReAct agent on Google Gemini learns the database schema, writes read-only SQL, checks its own work, runs the query and answers with a table and a chart.

Based on the query-pilot project (github.com/sinon1101/query-pilot).

![SQL Workspace](docs/screenshots/sakila-02-chart.png)

## Features

- **Hand-written ReAct loop.** It does not use framework auto tool execution. The loop owns message management, tool-call aggregation from streamed chunks, round limits, SQL error self-correction and guardrails.
- **Works on any MySQL database.** The schema catalog is learned at startup from `information_schema`: tables, views, columns, primary and foreign keys, ENUM values, and sampled low-cardinality values for entity linking. Personal-data columns (email, phone, address, password) are never sampled. The demo database is MySQL's Sakila DVD-rental sample.
- **Three tools.** `schema_search` finds the relevant tables with hybrid retrieval (lexical plus optional Redis vectors, fused with RRF) and links words in a question to the columns that hold them. `execute_sql` runs guarded, read-only SQL. `render_chart` builds deterministic ECharts options from real results.
- **Critic.** An independent LLM review before the agent converges catches SQL that runs but answers the wrong question. It fails open, so a Critic error never blocks an answer.
- **Router.** Rule-based tiers (chit-chat, simple or complex) decide the round budget and whether the Critic runs.
- **Observability.** Every step is saved as a trace and can be replayed in the Query History screen.
- **English by default.** Answers are in English whatever the language of the question or the data. SQL and data values are never translated.
- **Resilient model calls.** Explicit timeouts, bounded retries and classified, retryable error codes all the way to the UI.

## Architecture

```text
React SPA (/app)  ──SSE──▶  ChatController ──▶ QuestionRouter ──▶ AgentExecutor (ReAct loop)
                                                                  │   ├─ schema_search ─▶ HybridSchemaRetriever (lexical [+ Redis dense])
                                                                  │   │                     └─ SchemaCatalog (learned from MySQL metadata)
                                                                  │   ├─ execute_sql  ─▶ GuardedSqlExecutor ─▶ MySQL business DB (read-only account)
                                                                  │   ├─ render_chart
                                                                  │   └─ Critic (review before converging)
                                                                  └─▶ TraceService / ConversationService ─▶ MySQL application DB
Gemini (Spring AI 1.1.2 Google GenAI starter): chat + gemini-embedding-001
```

| Layer | Stack |
|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring AI 1.1.2 (`spring-ai-starter-model-google-genai`), JPA, JSqlParser 5.3 |
| Data | MySQL 8 with two databases: the read-only business database the agent queries (`sakila` by default) and an application database for history and traces. Redis Stack is optional, for vector search. |
| Frontend | React 19, TypeScript, Vite, Tailwind CSS, ECharts, Lucide |

## Quick start

**Requirements:** Java 21 and Maven 3.9, Node 20+ (only to rebuild the UI), MySQL 8 or Docker, and a [Google AI Studio](https://aistudio.google.com/) API key.

**1. Configure.** Copy the example file and fill in your own secrets. `.env` is gitignored and no password or key is stored anywhere in the repository.

```bash
cp .env.example .env
set -a; . ./.env; set +a
```

**2. Start MySQL with the Sakila demo data**, in one of two ways:

```bash
# With Docker (also starts Redis Stack): the init scripts in docker/mysql/init run on the first start
docker compose -f docker-compose.dev.yml up -d

# Or without Docker: a local MySQL 8 whose data folder survives reboots
scripts/dev-mysql.sh start
```

**3. Run the backend and open the app:**

```bash
mvn spring-boot:run
```

Open <http://localhost:8080>, which redirects to the UI at `/app/`. For frontend development, run `cd frontend && npm ci && npm run dev` (port 5173, proxying `/api` to 8080). To rebuild the bundled UI, run `npm run build` in `frontend/`; the output goes to `src/main/resources/static/app/`.

**Everything in Docker:** `docker compose up -d --build` starts the app, MySQL and Redis Stack. It needs the same variables from `.env`.

### Using your own database

Point QueryForge at any MySQL database. Create a read-only account that has `SELECT` on that database only, then set `BIZ_DB`, `BIZ_DB_USER`, `BIZ_DB_PASSWORD` and a one-sentence `SCHEMA_DESCRIPTION`. The schema is learned automatically at startup.

## Configuration

Everything is configured through environment variables (see `.env.example`).

| Variable | Default | Purpose |
|---|---|---|
| `GEMINI_API_KEY` | required | Gemini Developer API key. |
| `APP_DB_PASSWORD` | required | Password of the application database user (history and traces). |
| `BIZ_DB_PASSWORD` | required | Password of the read-only account that runs generated SQL. |
| `MYSQL_ROOT_PASSWORD` | required for Docker | Root password of the MySQL container. |
| `APP_DB_NAME`, `APP_DB_USER` | `queryforge` | Application database and its user. |
| `BIZ_DB`, `BIZ_DB_USER` | `sakila`, `agent_ro` | The database the agent queries, and the read-only account that reads it. |
| `DB_HOST`, `DB_PORT`, `DB_TIMEZONE` | `localhost`, `3307`, `UTC` | MySQL connection. |
| `SCHEMA_DESCRIPTION` | Sakila description | One sentence describing the database, used in the prompts. |
| `GEMINI_CHAT_MODEL` | `gemini-3.5-flash-lite` | Chat model (needs tool calling). |
| `GEMINI_EMBEDDING_MODEL` | `gemini-embedding-001` | Embedding model, fixed at 768 dimensions. |
| `REDIS_ENABLED` | `true` | Dense retrieval through Redis Stack. If Redis is down the app still starts and uses lexical retrieval only. |
| `LLM_TIMEOUT_SECONDS` | `60` | Total time limit for one model call, including retries and streaming. |

Agent limits live in `application.yml`: 7 or 10 rounds for simple or complex questions, 3 consecutive SQL failures, a 10-second query timeout, 200 rows returned and one Critic revision.

**Free-tier note:** the Gemini free tier allows about 15 requests per minute and 500 per day per model. One question uses roughly 4 to 6 calls. Run the evaluation with `--pace 15` to stay under the per-minute limit.

## API

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/chat/stream` | Chat over SSE. Events: `meta`, `delta`, `tool`, `step`, `done`, `error {code, message, retryable}` |
| POST | `/api/chat` | Synchronous JSON chat (used by the evaluation script) |
| GET | `/api/traces?conversationId=…` | Traces of one conversation |
| GET | `/api/traces/recent?limit=50` | Recent traces across conversations (Query History) |
| GET | `/api/traces/{id}` | Full step-by-step replay of one trace |
| GET | `/api/demo` | Demo-mode status: `enabled`, questions left today, per-visitor hourly limit |

A request body is `{"question": "...", "conversationId": "optional", "image": "optional data URI"}`.

## Security boundaries

Generated SQL passes through every one of these layers:

1. **`SqlGuard`.** A quote-aware lexical pre-scan rejects comments (`--`, `#`, `/* */`, and MySQL's *executable* `/*! */` comments) and stacked statements. A JSqlParser syntax tree then requires exactly one `SELECT`. It walks every subquery, CTE, `UNION` and `JOIN`, and rejects `INTO`, `FOR UPDATE/SHARE`, `@` variables, system schemas and functions such as `SLEEP`, `BENCHMARK` and `LOAD_FILE`.
2. **`GuardedSqlExecutor`.** Validation runs right before execution. The read-only `JdbcTemplate` is not a Spring bean, so no other code path can bypass the guard.
3. **MySQL account.** A dedicated read-only account has `SELECT` on the business database only, and the connection is `transaction_read_only=1`.
4. **JDBC limits.** A 10-second query timeout (the driver sends `KILL QUERY`) and at most 200 rows returned.
5. **Errors.** Structured (`SQL_REJECTED`, `SQL_TIMEOUT`, `SQL_ERROR`), with the account, host and JDBC URL stripped before anything reaches the model or the UI.

Secrets are read from environment variables only. Tests cover the guard with allowed and rejected cases (including a replay of real generated queries with no false rejections), and integration tests against a real MySQL show that writes still fail and `SLEEP(30)` is killed after about 10 seconds even when the application-layer guard is bypassed.

**Public demo mode** (`DEMO_MODE=true`) adds admission control in front of the agent, so a public URL cannot drain the Gemini quota:

- Each client IP gets sliding 1-hour and 24-hour question limits.
- A global daily budget resets at 00:00 UTC.
- A concurrency cap means only a few agent runs can execute at once.
- Questions longer than 500 characters are rejected.

A rejected request gets HTTP 429 with `Retry-After` and is never counted. Query History is scoped per visitor by an anonymous HttpOnly cookie, so visitors never see each other's questions.

**Not covered:** there is no `EXPLAIN`-based cost gate (expensive queries are bounded only by the timeout), no table or column allowlist and no field masking. Protection is claimed only for the categories that are tested.

## Deploy a public demo

`docker-compose.demo.yml` layers Caddy (automatic HTTPS) and demo mode on top of `docker-compose.yml`, and publishes no database ports. `scripts/deploy-demo.sh` takes a fresh Ubuntu VM all the way to a live URL. It runs on an Oracle Cloud Always Free ARM instance (2 OCPU, 12 GB) or on any small VPS:

```bash
git clone https://github.com/vinnyyv/queryforge && cd queryforge
scripts/deploy-demo.sh                 # or: scripts/deploy-demo.sh queryforge.duckdns.org
```

The script does the following:

- Installs Docker.
- Opens ports 80 and 443 in iptables. Oracle's Ubuntu images block them even when the cloud firewall allows them; the cloud firewall (the VCN security list) needs ingress rules for 80 and 443 too.
- Asks once for the Gemini API key, without echoing it.
- Generates the database passwords into a `chmod 600` `.env`.
- Builds and starts the containers.

Use a Gemini key from a Google Cloud project without billing. Then abuse can at most use up the free quota and never costs money.

## Evaluation

Ten English questions run against Sakila: `eval/questions-sakila.txt`. The expected answers in `eval/expected-sakila.json` were computed directly with SQL, so accuracy does not depend on the model's own claims.

```bash
python eval/run_eval.py --questions eval/questions-sakila.txt --expected eval/expected-sakila.json --pace 15
```

| Run on 2026-12-03 (`gemini-3.1-flash-lite`, Redis off, fresh database, Gemini free tier) | Result |
|---|---|
| Answers matching the SQL-computed ground truth | **10 / 10** |
| First-attempt SQL success | 10 / 10 |
| Completed with an answer | 10 / 10 |
| Questions that also produced a chart | 6 / 10 |
| Average time per question | 8.4 s |

This is a single run on a small set, so treat it as a sanity check rather than a benchmark. The script writes the per-question details (SQL, answer, timing) to `eval/results-*.json`; the run above is `eval/results-20261203-124626.json`. Because accuracy is judged by containment of the expected values, it checks the facts in the answer rather than its wording.

## Tests

```bash
set -a; . ./.env; set +a
mvn test                      # 180 tests; live Gemini and MySQL tests run when the credentials are set
cd frontend && npm test       # 12 tests: SSE parsing, event reducer, step rendering, state kept across pages
```

## Project structure

```text
src/main/java/io/github/vinnyyv/queryforge/
  agent/    ReAct loop, router, Critic, prompts, tool-call aggregation, LLM error classification
  tool/     schema_search, execute_sql, render_chart, SqlGuard, GuardedSqlExecutor
  rag/      schema catalog (learned from MySQL metadata) and hybrid retrieval
  memory/   conversation history
  trace/    execution traces and replay API
  web/      chat controller (SSE) and SPA routing
  config/   datasources, Gemini client, vector store
frontend/               React app (built into src/main/resources/static/app)
docker/mysql/init/      Sakila sample data and the read-only account script
eval/                   evaluation questions, expected answers and runner
scripts/dev-mysql.sh    local MySQL without Docker
```

## Third-party material and license

The Sakila sample database is included under its own BSD license; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). No license has been chosen for QueryForge itself yet.
