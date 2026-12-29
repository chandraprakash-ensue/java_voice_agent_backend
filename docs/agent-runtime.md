# Publishing and using an outbound agent

Java owns the agent record, worker assignment and ElevenLabs provisioning. The outbound worker uses its own ElevenLabs runtime key for the live conversation. Twilio still places the call, and Pipecat carries the audio. Java-mode outbound uses the provisioned conversational greeting and skips the legacy recorded introduction. The separate speech services remain available to legacy and inbound execution.

## Create a draft

Sign in as a tenant administrator of an active tenant. In Agents, select New agent, fill in the title, prompt, opening message, voice ID and language, then create the draft. The equivalent request uses the administrator's Bearer JWT.

```http
POST /api/v1/agents
Content-Type: application/json

{"title":"Welcome","systemPrompt":"Answer questions about our service.","openingMessage":"Hello, how can I help?","settings":{"provider":"ELEVENLABS","voiceId":"YOUR_VOICE_ID","language":"en"}}
```

The response is HTTP 201 with `status=DRAFT` and the Java `agentId`. The supported setting names are provider, voiceId and language. Language defaults to en and also supports hi. Use the voice ID from the assigned provider account. The same body works with PUT /api/v1/agents/{agentId}. Save changes before publishing.

## Configure the route

Use the returned tenant and agent UUIDs in the Java server's ignored local-secrets.properties. Replace the placeholders and select unused list indices. Reuse the worker entry if it already exists.

```properties
app.internal.workers[0].id=outbound-worker
app.internal.workers[0].token=${OUTBOUND_JAVA_SERVICE_TOKEN}
app.outbound.routes[0].tenant-id=<tenant-uuid>
app.outbound.routes[0].agent-id=<agent-uuid>
app.outbound.routes[0].worker-id=outbound-worker
app.outbound.routes[0].caller-number=+12025550100
app.outbound.routes[0].worker-url=http://host.docker.internal:7863
```

Replace the example caller with your approved Twilio number. Each agent needs an explicit route. For Java on the host use http://127.0.0.1:7863. For a private Docker network use the worker hostname and port 7861. Keep that listener private. Restart Java to load new assignments.

In the Python Compose environment set the following. Use the same two independent tokens in Java. Configure Java with `ELEVENLABS_API_KEY` for management. In Java Compose, `JAVA_ELEVENLABS_API_KEY` overrides the shared variable. Use keys from the same ElevenLabs workspace with separate management and conversation permissions where available.

```dotenv
OUTBOUND_CALL_HISTORY_MODE=java
OUTBOUND_VOICE_WORKER_ID=outbound-worker
OUTBOUND_JAVA_SERVICE_TOKEN=<worker-bearer-token>
JAVA_DISPATCH_TOKEN=<independent-dispatch-token>
JAVA_BACKEND_URL=http://host.docker.internal:8081
ELEVENLABS_API_KEY=<provider-key>
TWILIO_ACCOUNT_SID=<account>
TWILIO_AUTH_TOKEN=<token>
TWILIO_PUBLIC_URL=https://<public-worker-host>
```

Use distinct random tokens of at least 32 URL-safe characters. For direct Python execution use CALL_DIRECTION=outbound, CALL_HISTORY_MODE=java, VOICE_WORKER_ID and JAVA_SERVICE_TOKEN instead of the Compose aliases. Keep the existing private RECORDING_S3_* settings and persistent worker journal. See [outbound setup](outbound-calls.md) for startup and storage details. Set VITE_JAVA_BACKEND_URL to the Java origin in the panel.

## Publish and dial

1. Select Publish saved draft or send PATCH /api/v1/agents/{agentId}/status with `{"status":"PUBLISHED"}`. Java validates the worker assignment, then calls ElevenLabs directly using POST /v1/convai/agents/create or PATCH /v1/convai/agents/{agent_id} for an existing ID.
2. Confirm HTTP 200 with `provisioningStatus=READY`, `lastSyncedAt` and `outboundReady=true`. The external identifier stays server-side. A missing route or credentials returns 503. Invalid voice settings return 400. A rejected or uncertain provider operation leaves the agent in DRAFT.
3. Select the agent on Dashboard and enter the destination in E.164 format. For an isolated mock call use POST /api/v1/calls with a unique Idempotency-Key and `{"agentId":"<agent-uuid>","toNumber":"+12025550101"}`. Expect HTTP 202. The private /dialout request includes a runtime snapshot with the provider ID, voice, language, prompt and greeting. Verify progress, transcripts and playback in history. With real services, publication creates or updates an external resource and dialing can incur charges.
4. To edit, move a published agent to DRAFT, save and republish. The worker updates the same external ID. Publication waits for active outbound calls to finish. Existing published records from before V10 require this cycle before dialing. Archival and soft deletion retain the external agent and call history.

An unconfirmed creation is marked UNCERTAIN. A process interruption may leave SYNCING. Check the provider account for the Java agent UUID tag and reconcile the stored ID and state through an authorized operator before retrying. Never clear an uncertain creation blindly. Existing queued reservations from before V10 lack a runtime snapshot and require operator review. Keep the worker identity and provider account stable across restarts.
