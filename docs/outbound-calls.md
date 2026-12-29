# Single outbound calls

## API

`POST /api/v1/calls` uses the tenant administrator's JWT and requires an `Idempotency-Key` header. Generate one key per intended call. Repeat the same key and payload if the response is lost. Keys are scoped to the tenant, accept 1–128 letters, digits, dots, underscores or hyphens, and are retained with soft-deleted calls.

```http
POST /api/v1/calls
Authorization: Bearer <tenant-admin-jwt>
Idempotency-Key: 579760fd-a95f-4767-9a91-3776854f55cc
Content-Type: application/json

{"agentId":"10000000-0000-4000-8000-000000000002","toNumber":"+12025550101","customerName":"Test Customer","companyName":"Example"}
```

The response is HTTP 202. A new reservation starts in `QUEUED` with a null `callSid`. A replay returns the current identity and status for the same reservation.

```json
{"callId":"866c052b-3a62-4d2d-9921-ab0d4946ecf4","tenantId":"10000000-0000-4000-8000-000000000001","agentId":"10000000-0000-4000-8000-000000000002","callSid":null,"status":"QUEUED"}
```

The destination uses E.164. Customer and company are optional strings up to 200 characters. An enabled tenant administrator can dial through a published agent in the administrator's active tenant. HTTP 400 indicates validation failure, 401/403 indicate authentication or authorization failure, 404 indicates an inaccessible agent, 409 indicates an unpublished agent or an idempotency conflict, and 503 indicates unavailable outbound routing.

Java delivers the following payload to the worker's **private** `POST /dialout` using `Authorization: Bearer <JAVA_DISPATCH_TOKEN>`. The private endpoint returns HTTP 202 after writing the reservation to the worker journal. The legacy public app retains its existing `/dialout` contract in legacy mode.

```json
{"callId":"866c052b-3a62-4d2d-9921-ab0d4946ecf4","tenantId":"10000000-0000-4000-8000-000000000001","agentId":"10000000-0000-4000-8000-000000000002","workerId":"outbound-worker","to_number":"+12025550101","from_number":"+12025550100","customer_name":"Test Customer","company_name":"Example"}
```

The public worker accepts signed Twilio callbacks at `/twilio/outbound/{callId}/status` and `/twilio/outbound/{callId}/recording`. A callback can bind a CallSid before the provider request returns. The media stream uses the existing tokenized `/ws/{token}` path. Java attaches the SID and receives progress, transcripts, turns and recording metadata through its existing worker APIs.

## Setup

Add the outbound worker credential and routing entries to the Java backend's ignored `local-secrets.properties`. Choose unused list indexes so that existing inbound worker entries remain in place.

```properties
app.internal.workers[1].id=outbound-worker
app.internal.workers[1].token=${OUTBOUND_JAVA_SERVICE_TOKEN}
app.outbound.routes[0].tenant-id=10000000-0000-4000-8000-000000000001
app.outbound.routes[0].agent-id=10000000-0000-4000-8000-000000000002
app.outbound.routes[0].worker-id=outbound-worker
app.outbound.routes[0].caller-number=+12025550100
app.outbound.routes[0].worker-url=http://host.docker.internal:7863
```

Inject the referenced service token into Java alongside its existing database, JWT and storage settings. Configure a separate `JAVA_DISPATCH_TOKEN` of at least 32 characters on Java and Python. The private worker URL handles dialing. Java signs recording playback URLs directly using the configured S3 credentials.

For Python Compose, set `OUTBOUND_CALL_HISTORY_MODE=java`, `OUTBOUND_VOICE_WORKER_ID=outbound-worker` and `OUTBOUND_JAVA_SERVICE_TOKEN` to the token registered in Java. For a direct Python process use `CALL_DIRECTION=outbound`, `CALL_HISTORY_MODE=java`, `VOICE_WORKER_ID` and `JAVA_SERVICE_TOKEN`. Set `JAVA_BACKEND_URL`, the existing Twilio account and auth settings, and the private `RECORDING_S3_*` settings. Set `TWILIO_PUBLIC_URL` to the HTTPS host for the public worker. Compose exposes the public worker on port 7860 and the private listener on host port 7863. On a private Docker network use the worker's port 7861 directly. Keep the private listener outside public ingress. For Java running directly on the host, use `http://127.0.0.1:7863` as the worker URL.

Start Java with `docker compose up --build agent-server` and the outbound worker with `docker compose up --build agent` from their respective repositories. Start the React panel with `npm run dev` and point `VITE_JAVA_BACKEND_URL` at Java.

## Verification and recovery

1. Use an isolated database, a published test agent and a mocked Twilio client and storage. A call initiation with a real provider configured can place a billable call.
2. Open the development Swagger UI at `http://localhost:8081/swagger-ui/index.html`. Authorize using `bearerAuth` and submit the request above. Repeat the key with the same payload and confirm the same ID. Change the destination with the same key and confirm HTTP 409.
3. Use `GET /api/v1/calls/{callId}` to observe the status and CallSid. Simulate initiated, ringing, answered and completed callbacks. Re-send an earlier callback and check the final status. Exercise failed, busy, canceled and unanswered statuses on separate reservations.
4. Sign in to the React panel as the fixture tenant admin. Select the published agent, fill the destination and customer details and submit. Check status, live messages, history, transcript download and recording playback. Repeat the history check using a separate tenant.
5. Restart the worker with the **same** persistent `recordings/java/{workerId}` directory. Java can replay a dispatch request whose acknowledgment was lost. Queued Python requests resume. Once Python claims a request for Twilio, it never dials that Java call ID again. A late signed callback can reconcile an ambiguous request.

An ambiguous Twilio failure can leave the call at `IN_PROGRESS` with `TWILIO_DISPATCH_UNCONFIRMED` until a trusted callback arrives. If the process stops between claiming the request and sending it, the provider outcome is also treated as uncertain. Check Twilio before manually placing a replacement call. Keep one persistent journal per worker ID and retain it across restarts. The dispatch and idempotency fields are stored in V7 call metadata, so this flow requires no additional migration.

## Outbound implementation files

| Repository | Files |
| --- | --- |
| Java | Added `InitiateCallRequest.java`, `OutboundCallService.java`, `OutboundDispatcher.java`, `OutboundProperties.java` and this guide. Extended `CallHistoryController.java`, `CallHistoryService.java`, `CallLogRepository.java`, `InternalCallService.java`, `WorkerCallAccess.java`, `InternalWorkerRegistry.java`, `InternalWorkerSecurityConfig.java`, `SecurityConfig.java`, `InternalCallIntegrationTest.java` and `compose.yaml`. |
| Python | Added `app/outbound.py` and `tests/test_outbound_java.py`. Extended `app/agent.py`, `app/dashboard_api.py`, `app/history_signer.py`, `app/java_history.py`, `app/server_security.py`, `docker-compose.yml`, `.env.example` and `.env.production.example`. |
| React | Updated `InitiateCall.tsx`, `LiveTranscript.tsx`, `DashboardPage.tsx`, `ServerScopeContext.tsx` and `voiceApi.ts`. |
