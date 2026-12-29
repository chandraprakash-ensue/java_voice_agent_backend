# Inbound call history integration

## Configure the Java backend

The internal API uses independent opaque Bearer credentials. Configure one entry per trusted voice worker and one or more inbound account/number routes per worker. An empty worker list disables authenticated access.

Set the following in the backend's existing ignored `local-secrets.properties` file or equivalent deployment configuration. Replace the sample account SID and called number, and supply the UUIDs of an active tenant and its published, non-deleted agent.

```properties
app.internal.workers[0].id=inbound-worker
app.internal.workers[0].token=${VOICE_WORKER_TOKEN}
app.internal.workers[0].routes[0].tenant-id=<tenant-uuid>
app.internal.workers[0].routes[0].agent-id=<agent-uuid>
app.internal.workers[0].routes[0].twilio-account-sid=AC00000000000000000000000000000000
app.internal.workers[0].routes[0].called-number=+919000000001
```

Use `routes[1]`, `routes[2]` and so on for additional routes assigned to that worker. Use `workers[1]` for a separate worker credential. Each account/number pair must resolve to a single tenant and agent across the configuration. Multiple workers may have that route with their own distinct credentials.

Generate a random URL-safe token and supply it through the environment before starting the backend. For example, in PowerShell:

```powershell
$bytes = New-Object byte[] 32
$random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $random.GetBytes($bytes) } finally { $random.Dispose() }
$env:VOICE_WORKER_TOKEN = [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
```

For container deployments, inject the same environment variable into the Java container through the deployment's secret configuration. Workers receive their assigned token through their own secret configuration. Restart the Java backend when changing route assignments or rotating credentials.

## API contract

All six internal call operations require `Authorization: Bearer <worker-token>`.

`POST /api/v1/internal/calls` accepts the following JSON.

```json
{
  "callSid": "CA00000000000000000000000000000001",
  "direction": "INBOUND",
  "twilioAccountSid": "AC00000000000000000000000000000000",
  "fromNumber": "+919999999999",
  "toNumber": "+919000000001",
  "startedAt": "2026-01-01T10:00:00Z"
}
```

The caller number is optional and can hold Twilio's anonymous caller value. The called number must be in E.164 format and the start time must be an ISO-8601 instant. The backend resolves ownership from the authenticated worker's configured account and called number. A new registration returns HTTP 201 and status `QUEUED`. A retry for the same CallSid and route returns HTTP 200 with the existing identity and current status.

`GET /api/v1/internal/calls/by-sid/{callSid}` returns HTTP 200 with the same response shape when the worker has the call's tenant and agent assignment.

```json
{
  "callId": "01234567-89ab-4cde-8f01-23456789abcd",
  "tenantId": "12345678-90ab-4cde-8f01-23456789abcd",
  "agentId": "23456789-01ab-4cde-8f01-23456789abcd",
  "callSid": "CA00000000000000000000000000000001",
  "status": "QUEUED"
}
```

| HTTP status | Meaning |
| --- | --- |
| 400 | Invalid request or CallSid |
| 401 | Missing or invalid worker credential |
| 403 | Unassigned or unknown route, unavailable agent/tenant, or forbidden internal operation |
| 404 | GET for an unknown, unauthorized or soft-deleted call, or POST retry of a soft-deleted call on its original route |
| 409 | CallSid already registered with conflicting ownership, direction or route |

## Manual verification

Start the backend with the `dev` profile and the worker configuration above against a disposable development database. From the Java repository, run:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
```

In a separate PowerShell terminal, supply the same worker token through its environment variable. Use the actual account and called number from your configured test route.

```powershell
$headers = @{ Authorization = "Bearer $env:VOICE_WORKER_TOKEN" }
$baseUrl = 'http://localhost:8081/api/v1/internal/calls'
$sid = 'CA' + [Guid]::NewGuid().ToString('N')
$body = @{
    callSid = $sid
    direction = 'INBOUND'
    twilioAccountSid = 'AC00000000000000000000000000000000'
    fromNumber = 'anonymous'
    toNumber = '+919000000001'
    startedAt = [DateTime]::UtcNow.ToString('o')
} | ConvertTo-Json

$first = Invoke-RestMethod -Method Post -Uri $baseUrl -Headers $headers -ContentType 'application/json' -Body $body
$retry = Invoke-RestMethod -Method Post -Uri $baseUrl -Headers $headers -ContentType 'application/json' -Body $body
$lookup = Invoke-RestMethod -Method Get -Uri "$baseUrl/by-sid/$sid" -Headers $headers
$first
$first.callId -eq $retry.callId -and $first.callId -eq $lookup.callId
```

The three responses should share a call ID and the configured tenant and agent UUIDs. The final expression should be true. Use an HTTP client or the development Swagger UI at `http://localhost:8081/swagger-ui/index.html` to inspect response codes. Authorize with the worker credential using the `workerAuth` scheme.

Additional checks:

- Send the GET and POST without authorization, with an invalid worker token, and with a normal user JWT. Expect 401.
- Submit a new CallSid with an account or called number outside the worker's routes. Expect 403.
- Use a separately configured worker assigned to a different agent. GET for the first call returns 404. POST using the existing CallSid with the second worker's own route returns 409.
- A worker token sent to `GET /api/v1/auth/me` returns 401. Existing user JWT authentication continues to use `bearerAuth`.

## Call ingestion and history

In the development Swagger UI or Postman use the registration result's callId for each path below. Choose workerAuth for the six internal operations. In Postman set Bearer authentication with the raw worker token. The examples assume one registered test call. Substitute real fixture UUIDs and a private test bucket.

| Method and path under /api/v1/internal/calls | Request example | Result |
| --- | --- | --- |
| POST on the collection | Registration example above | 201 or 200 identity |
| GET /by-sid/{callSid} | No body | 200 identity |
| PATCH /{callId} | `{"status":"CONNECTED","providerSequence":1,"answeredAt":"2026-01-01T10:00:01Z"}` | 200 lifecycle fields, identity and merged metadata |
| PUT /{callId}/turns/{turnIndex} | `{"userText":"Hello","agentText":"Welcome","responseSeconds":0.8,"routeMs":52,"interrupted":false}` | 201 or 200 turn with id and turnIndex |
| PUT /{callId}/transcript-lines/{seq} | `{"role":"USER","content":"Hello","offsetMs":120}` | 201 or 200 line with id and seq |
| PUT /{callId}/recordings/{recordingSid} | `{"status":"PENDING"}` | 201 or 200 recording with recordingId |

Use positive turn and line numbers. Repeating a transcript identity with different content returns 409. Turns allow filling blanks, missing measurements and a permanent interruption flag. Positive measured values are averaged, as zero represents missing latency in the worker. A conflicting finalized value returns 409. PATCH ignores nulls, earlier provider sequences and backward states. The first terminal state wins. Only attach an absent CallSid once. The provider sequence is the Twilio SequenceNumber, scoped to one call.

After successful private uploads send the following PUT and PATCH bodies respectively. Replace placeholders including the recording SID with the actual identifier from the path.

```json
{"status":"AVAILABLE","contentType":"audio/wav","sizeBytes":4100,"durationSeconds":2,"storageBucket":"private-calls","storageKey":"tenants/{tenantId}/agents/{agentId}/calls/{callId}/recordings/{recordingSid}.wav"}
```

```json
{"status":"COMPLETED","endedAt":"2026-01-01T10:00:03Z","durationSeconds":2,"callJsonBucket":"private-calls","callJsonStorageKey":"tenants/{tenantId}/agents/{agentId}/calls/{callId}/call.json"}
```

### User access

POST `/api/v1/auth/login` with `{"email":"admin@example.test","password":"<test password>"}`. Use the response accessToken in bearerAuth and verify GET `/api/v1/auth/me`. Tenant administrators use `/api/v1/calls`. Super administrators use `/api/v1/admin/tenants/{tenantId}/calls` for reads. Use GET for every row below.

| Suffix | Result |
| --- | --- |
| Collection | Paginated calls with agent title and latest available recording ID |
| /summary | Filtered aggregate metrics |
| /{callId} | Call and first 100 recording summaries |
| /{callId}/turns | Paginated turns in ascending index order |
| /{callId}/transcript-lines | Ordered array, afterSeq defaults to 0, limit defaults to 100 |
| /{callId}/transcript/download | UTF-8 text generated from persisted lines in batches |
| /recordings | Paginated recording summaries |
| /{callId}/recordings | Paginated recordings for one call |
| /{callId}/recordings/{recordingId}/playback | `{"url":"<temporary HTTPS URL>","expiresIn":120}` |

The tenant-only DELETE suffixes are `/{callId}` and `/{callId}/recordings/{recordingId}`. They return 204 and retain the stored records and objects. An inaccessible call or recording returns 404. Invalid inputs return 400. Authentication and permission failures return 401 and 403. Playback returns 503 for missing configuration and 502 for signer failure.

Pages use zero-based page and size 1–100, default 20. Example response for an empty page is `{"content":[],"page":0,"size":20,"totalElements":0,"totalPages":0,"first":true,"last":true}`. Both list and summary support agentId, status, direction, fromDate, toDate and case-insensitive search across phone numbers, customer, company and CallSid. Dates are inclusive UTC calendar dates based on startedAt with createdAt as fallback.

Total calls counts visible matches. Completed counts COMPLETED. Connected counts answered calls and calls in CONNECTED or COMPLETED. Failed counts FAILED, NOT_CONNECTED, BUSY, NO_ANSWER and CANCELED. These groups can overlap. Total and mean duration use known durations in seconds. Average response seconds and route milliseconds are unweighted means of measured per-call averages. Missing means are null.

The panel also uses existing GET routes under `/api/v1` for selection. Tenant admins use `/agents`. Super Admins use `/admin/tenants` and `/admin/tenants/{tenantId}/agents`. The Python media WebSocket at `/ws/{token}` is for Twilio. The panel polls Java for transcripts.

## Isolated integration setup

Use a disposable PostgreSQL database and a private test bucket. Keep production workers on the default `CALL_HISTORY_MODE=legacy` until deployment approval. Supply the following values from server-side secrets or the existing ignored configuration.

| Component | Settings |
| --- | --- |
| Java | Existing datasource, JWT and worker routes above. Set the five storage variables below, `JAVA_DISPATCH_TOKEN` for outbound dispatch and `PLAYBACK_TTL_SECONDS` (1–300, default 120). |
| Inbound worker | `CALL_HISTORY_MODE=java`, `VOICE_WORKER_ID` matching the configured worker, `JAVA_BACKEND_URL` without an API suffix and `JAVA_SERVICE_TOKEN` matching its opaque credential. Use a distinct shared `JAVA_DISPATCH_TOKEN` of at least 32 random characters. |
| Twilio and speech | Existing `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_PUBLIC_URL`, `TWILIO_RECORD_CALLS` and existing provider settings. Use signed test callbacks for verification. |
| Storage | `RECORDING_S3_ENDPOINT`, `RECORDING_S3_REGION`, `RECORDING_S3_BUCKET`, `RECORDING_S3_ACCESS_KEY`, `RECORDING_S3_SECRET_KEY`. Require a private bucket with public access disabled. Set `KEEP_LOCAL_RECORDINGS=false` to exercise uploads. |
| React | `VITE_JAVA_BACKEND_URL=http://localhost:8081`. The browser receives user JWTs and temporary playback URLs. |

Java uses the HTTPS S3 endpoint with path-style addressing to sign playback URLs and read call archives. Transcript downloads prefer PostgreSQL lines. When those are absent, Java checks the archive's tenant, agent and call IDs and reads the spoken transcript from call.json (maximum 8 MiB). Java Compose accepts `JAVA_RECORDING_S3_ACCESS_KEY` and `JAVA_RECORDING_S3_SECRET_KEY` as overrides. Prefer read-only credentials for Java and upload credentials for Python, scoped to the private bucket where supported. The inbound compatibility listener remains private.

For Docker Desktop run `docker compose up --build agent-server` in the Java project and `docker compose --profile inbound up --build inbound-agent` in the Python project with the isolated configuration. The two projects default to `host.docker.internal` on ports 8081 and 7861. The worker exposes public webhook traffic separately on host port 7862. For hosts without loopback forwarding, attach both containers to one private Docker network and use `http://agent-server:8081` and `http://inbound-agent:7861` respectively. Supply Java worker credentials via the mounted secrets file or explicitly inject its referenced environment variables into the Java container. Run `npm ci` and `npm run dev` in client_panel and open http://localhost:5173.

### Verification checklist

1. Publish a test agent on an active tenant, map the worker and run the Swagger registration and retry checks above.
2. Submit a signed POST to `/twilio/inbound`. Verify invalid signatures fail, and the returned media token permits only its registered CallSid and account. Use synthetic media events.
3. Confirm the live transcript, ordered turns and latency metrics. Configure the inbound number's call progress callback separately as POST `/twilio/status`. Send signed completion, duplicate and late ringing events. The final provider result determines completion.
4. Simulate POST `/twilio/recording` with a matching recording SID and account URL. Check both canonical object keys and the Java references. Simulate a storage outage and restart the worker using the same persistent recordings volume. Confirm that the same IDs are used and acknowledged files leave the delivery queue.
5. Sign in to the panel, filter the call logs and check transcript download and playback. Repeat as a different tenant and a read-only Super Admin. Soft delete a recording and then the call. Verify that the history, metrics and child routes exclude deleted records.

Each worker ID needs its own persistent `recordings/java/{workerId}` directory and a single delivery process. The SQLite journal holds pending payloads and stable counters. HTTP delivery uses up to three attempts per request, followed by up to eight journal attempts for transient failures. Permanent failures and exhausted events are retained for recovery after correcting the issue and restarting. Protect that volume as sensitive data. A failed registration rejects the webhook before a media session starts. A missing terminal callback can leave a call active.

## Files by repository

### agent-server

Java paths below are relative to `src/main/java/com/calling/agent_server`. This inventory includes ingestion work already present in the current commit.

- Added controllers and shared reads in `admin/controller/AdminCallHistoryController.java`, `call/controller/CallHistoryController.java`, `call/controller/HistoryReads.java` and `call/controller/CallIngestionController.java`.
- Added DTOs in `call/dto/` — `CallHistory.java`, `UpdateCallRequest.java`, `UpdatedCallResponse.java`, `TurnRequest.java`, `TurnResponse.java`, `TranscriptLineRequest.java`, `TranscriptLineResponse.java`, `RecordingRequest.java` and `RecordingResponse.java`.
- Added `call/repository/CallHistoryQueries.java` and services in `call/service/` — `CallHistoryService.java`, `CallIngestionService.java`, `WorkerCallAccess.java` and `CallStorage.java`.
- Updated `call/controller/InternalCallController.java`, `call/service/InternalCallService.java`, `config/InternalWorkerSecurityConfig.java` and `config/SecurityConfig.java`.
- Updated repositories in `call/repository/` — `CallLogRepository.java`, `CallRecordingRepository.java`, `CallTranscriptLineRepository.java` and `CallTurnRepository.java`.
- Updated tests under `src/test/java/com/calling/agent_server/` — `call/InternalCallIntegrationTest.java` and `config/OpenApiDevelopmentIntegrationTest.java`.
- Updated `compose.yaml` and `docs/internal-call-api.md`. V7 and V8 remain unchanged.

### garcia_voice_agent

- Added `app/java_api.py`, `app/java_history.py`, `app/history_signer.py` and `tests/test_java_history.py`.
- Updated `app/agent.py`, `app/call_log.py`, `app/call_store.py`, `app/script.py`, `app/server_security.py`, `app/turn_latency.py`, `app/twilio_recording.py`, `app/ws_auth.py`, `inbound/server.py` and `inbound/webhook.py`.
- Updated `.env.example`, `.env.production.example` and `docker-compose.yml`.

### client_panel

- Updated `.env.example`, `vite.config.ts`, `src/App.tsx`, `src/index.css`, `src/context/ServerScopeContext.tsx`, `src/hooks/useCalls.ts` and `src/lib/voiceApi.ts`.
- Updated components in `src/components/` — `CallLogsTable.tsx`, `InitiateCall.tsx`, `KpiCards.tsx`, `LiveTranscript.tsx`, `RecordingButton.tsx`, `ServerSelect.tsx`, `TranscriptDrawer.tsx`, `TranscriptMessage.tsx` and `shell/UserMenu.tsx`.
- Updated `src/pages/CallLogsPage.tsx`, `src/pages/DashboardPage.tsx` and `src/pages/RecordingsPage.tsx`.
- Removed obsolete panel files `src/components/ServerInfoModal.tsx`, `src/hooks/useServerHealth.ts`, `src/lib/servers.ts`, `src/lib/supabase.ts` and `src/lib/transcriptDisplay.ts`.
