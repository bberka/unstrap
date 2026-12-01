# Local Network (LAN) API

unstrap includes an optional, off-by-default HTTPS server for local tools such as Home Assistant, desktop dashboards, and local-first archives (for example, ZeppBridge). Enable and configure it in **You -> Your data -> Local server**.

## Transport, Auth, and Discovery

- **Protocol:** HTTP/1.1 over TLS (default port `8443`, configurable).
- **TLS certificate:** Self-signed ECDSA P-256 X.509v3 certificate generated once on-device and stored in app-private storage. Clients should pin the certificate's SHA-256 fingerprint shown in settings (and encoded in the QR code) rather than disabling TLS verification in production.
- **Authentication:** Every endpoint requires `Authorization: Bearer <token>` (RFC 6750), compared in constant time.
  - Missing or invalid tokens return `401 Unauthorized` with `WWW-Authenticate: Bearer realm="unstrap"` and `{"error":"unauthorized"}`.
  - Rotating the token in settings immediately closes all open HTTP/SSE connections.
- **Methods:** Read-only (`GET`). Other methods return `405 Method Not Allowed` with `Allow: GET`. Unknown paths return `404 Not Found`.
- **QR pairing URI:**
  ```
  unstrap://lan?host=<ip>&port=<port>&token=<token>&fp=<sha256-hex>
  ```
  `fp` is the lowercase 64-character SHA-256 hex digest of the DER-encoded server certificate.
- **Optional mDNS / DNS-SD (RFC 6762 / 6763):** When enabled in settings, unstrap advertises:
  - Service type: `_unstrap._tcp.`
  - Service name: `unstrap`
  - TXT records: `v=1` and `fp=<first-16-hex-chars-of-sha256>` (no token or health data is broadcast).
- **Lifecycle policies:** The server can be restricted to Wi-Fi only (on by default) and/or charging only. While paused by policy, the socket is closed and mDNS is unregistered.

## Endpoints (`/v1`)

### `GET /v1/status`

Returns server metadata and the current strap state.

**Response (`200 OK`, `application/json`):**
```json
{
  "apiVersion": 1,
  "appVersion": "3.1.4",
  "serverTime": 1796121627,
  "liveHeartRateAllowed": true,
  "connection": {
    "state": "connected",
    "batteryPercent": 93,
    "firmware": "3.27.0.1",
    "charging": false
  },
  "sync": {
    "lastSuccess": 1796121544,
    "lastAttempt": null,
    "failingSince": null
  },
  "wearState": {
    "worn": true,
    "at": 1796121564
  }
}
```

**`connection.state` values:**
- `"not_paired"`, `"disconnected"`, `"connecting"`, `"bluetooth_off"`, `"authenticating"`
- `"connected"` (adds `batteryPercent`, `firmware`, `charging`)
- `"failed"` (adds `reason`, `keyRejected`)

`wearState` is `null` if no wear event has been recorded yet.

---

### `GET /v1/events`

Long-lived Server-Sent Events stream (`Content-Type: text/event-stream; charset=utf-8`, `Cache-Control: no-cache`).

On connect, the server immediately sends a `snapshot` event with current state, then streams updates as they occur. Every 25 seconds, the server sends a keepalive comment (`: keepalive`).

| Event | When emitted | JSON `data` shape |
| --- | --- | --- |
| `snapshot` | Immediately on connect | `{"serverTime": <epoch>, "connection": {...}, "sync": {...}, "todaySteps": {...}\|null, "wearState": {...}\|null}` |
| `connection` | Strap connection, battery, or charging state changes | Same object as `connection` in `/v1/status` |
| `syncEnded` | A strap sync completes | `{"at": <epoch>, "sync": {"lastSuccess": ..., "lastAttempt": ..., "failingSince": ...}}` |
| `todaySteps` | Today's step totals update | `{"steps": <int>, "distanceMeters": <int>, "calories": <int>, "plausible": <bool>}` |
| `wearState` | Strap put on or taken off | `{"worn": <bool\|null>, "at": <epoch>}` |
| `healthAlert` | Strap raises a health alert | `{"at": <epoch>, "type": <int>, "value": <int>}` |

---

### `GET /v1/events/heart-rate`

Opt-in Server-Sent Events stream for real-time 1 Hz heart rate readings from the strap.

- Returns `403 Forbidden` (`{"error":"live heart rate over LAN is disabled in settings"}`) unless **Allow live heart rate** is enabled in Local server settings.
- Live heart rate measurement on the strap is reference-counted: it activates only while at least one authorized client is connected to this endpoint, stops immediately when the last client disconnects (or when the setting is turned off), and automatically yields during firmware updates (DFU).

**Stream format (`200 OK`, `text/event-stream; charset=utf-8`):**
```text
event: heartRate
data: {"bpm":69,"at":1796121632}

event: heartRate
data: {"bpm":68,"at":1796121633}

: keepalive
```

---

### `GET /v1/sync/changes`

Incremental pull of records added or updated in `[since, serverTime]`. Tables and column names match the canonical CSV backup schema (`CsvTables.kt`).

**Query parameters:**
- `since` (optional, default `0`): non-negative integer Unix timestamp in seconds. Malformed or negative values return `400 Bad Request`.
- `limit` (optional, default `25000`, max `100000`): maximum total rows returned across all tables.

**Response (`200 OK`, `application/json`):**
```json
{
  "apiVersion": 1,
  "since": 0,
  "nextSince": 1796121634,
  "hasMore": false,
  "rowCount": 3,
  "tables": {
    "heart_rate": {
      "columns": ["time", "epoch", "bpm", "source"],
      "rows": [
        ["2026-11-23T23:43:00Z", 1795477380, 61, 0],
        ["2026-11-23T23:44:00Z", 1795477440, 61, 0],
        ["2026-11-23T23:45:00Z", 1795477500, 61, 0]
      ]
    }
  }
}
```

Empty tables are omitted from `tables`. Persist `nextSince` after processing a response with `hasMore: false`, and call `/v1/sync/changes?since=<nextSince>` whenever a `syncEnded` event arrives on `/v1/events`.

---

### `GET /v1/backup.zip`

Streams a full backup archive (`Content-Type: application/zip`, chunked transfer encoding) in the exact format produced by **You -> Your data -> Export CSV** (`heart_rate.csv`, `activity_minute.csv`, `sleep_session.csv`, `skin_temperature.csv`, `hrv.csv`, `workout.csv`, `settings.json`, etc.). Use this for initial full imports, then switch to `/v1/sync/changes` for incremental updates.

## Client Examples

### `curl`

Set your phone's address and bearer token:
```bash
export UNSTRAP_URL="https://192.168.0.4:8443"
export UNSTRAP_TOKEN="<bearer-token>"
```

Check status (use `-k` for quick local testing, or `--pinnedpubkey` / certificate pinning in scripts):
```bash
curl -k -H "Authorization: Bearer $UNSTRAP_TOKEN" "$UNSTRAP_URL/v1/status"
```

Stream events:
```bash
curl -k -N -H "Authorization: Bearer $UNSTRAP_TOKEN" "$UNSTRAP_URL/v1/events"
```

Stream live heart rate (requires **Allow live heart rate** enabled):
```bash
curl -k -N -H "Authorization: Bearer $UNSTRAP_TOKEN" "$UNSTRAP_URL/v1/events/heart-rate"
```

Pull incremental changes since an epoch timestamp:
```bash
curl -k -H "Authorization: Bearer $UNSTRAP_TOKEN" "$UNSTRAP_URL/v1/sync/changes?since=1796121544"
```

Download a full backup ZIP:
```bash
curl -k -H "Authorization: Bearer $UNSTRAP_TOKEN" -o unstrap-backup.zip "$UNSTRAP_URL/v1/backup.zip"
```

### Python (with SHA-256 certificate pinning)

```python
import hashlib
import json
import ssl
import urllib.request

HOST = "192.168.0.4"
PORT = 8443
TOKEN = "<bearer-token>"
EXPECTED_FP = "<64-char-lowercase-sha256-hex>"

# Fetch and verify the server certificate fingerprint
pem = ssl.get_server_certificate((HOST, PORT))
der = ssl.PEM_cert_to_DER_cert(pem)
actual_fp = hashlib.sha256(der).hexdigest()
if actual_fp != EXPECTED_FP.lower().replace(":", ""):
    raise RuntimeError(f"TLS fingerprint mismatch: {actual_fp}")

ctx = ssl.create_default_context(cadata=pem)
ctx.check_hostname = False

req = urllib.request.Request(
    f"https://{HOST}:{PORT}/v1/status",
    headers={"Authorization": f"Bearer {TOKEN}"},
)
with urllib.request.urlopen(req, context=ctx) as resp:
    print(json.loads(resp.read().decode()))
```
