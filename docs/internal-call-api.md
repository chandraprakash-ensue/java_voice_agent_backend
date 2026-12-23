# Internal inbound call registration

## Configure the Java backend

The internal API uses independent opaque Bearer credentials. Configure one entry per trusted voice worker and one or more inbound account/number routes per worker. An empty worker list disables authenticated access.

Set the following in the backend's existing ignored `local-secrets.properties` file or equivalent deployment configuration. Replace the sample account SID and called number, and supply the UUIDs of an existing active tenant and its non-deleted agent.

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

Both endpoints require `Authorization: Bearer <worker-token>`.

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
