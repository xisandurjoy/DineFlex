# DineFlex queue interfaces

## Public routes

| Method and path | Purpose |
| --- | --- |
| `GET /r/{slug}/queue` | Restaurant registration form |
| `POST /r/{slug}/queue` | Join using `name`, `phone`, and `guests`. Redirects to the private link. |
| `GET /r/{slug}/track/{token}` | Private serial, live status, groups ahead, estimated wait, and currently called serials |
| `POST /r/{slug}/track/{token}` | Cancel the guest's own entry with `action=CANCELLED` |
| `GET /r/{slug}/tv` | Public serial display |
| `GET /api/public/{slug}/queue/{token}` | Private queue state as JSON |
| `GET /api/public/{slug}/display` | Called and upcoming serial numbers, restaurant name, and pause flag |
| `GET /health` | MongoDB readiness. Returns HTTP 200 with `UP` or HTTP 503 with `DOWN`. |

Public JSON tracking supplies `serial`, `status`, `guests`, `position`, `calledSerials`, `calledAt`, and `callDeadline`. The older `called` field returns the first called serial for compatibility. Use `calledSerials` for the full list. Private links contain bearer credentials. Public display responses omit guest details and tracking tokens.

## Staff routes

| Method and path | Purpose |
| --- | --- |
| `GET /ops`, `/ops/queue`, `/ops/history`, `/ops/settings` | Queue redirect, active queue, recent history, and settings |
| `GET /ops/reports`, `/ops/reports/export.csv` | Queue aggregates with business-day filters, printable view, and CSV export |
| `GET /ops/qr`, `/ops/qr/queue.png` | Printable restaurant poster and 1600 × 1600 registration PNG. Use `download=true` for an attachment. |
| `GET /ops/tv` | Redirect to the current restaurant's public TV |
| `POST /ops/queue` | Staff walk-in registration |
| `POST /ops/queue/next` | Call the first waiting serial independently of existing calls |
| `POST /ops/queue/call-selected` | Call up to 50 waiting serials as one transaction using repeated `ids` form fields |
| `POST /ops/queue/{id}/action` | Apply `CALL`, `RECALL`, `COMPLETE`, `COMPLETE_AND_NEXT`, `SKIP`, `RESTORE`, or `CANCEL`. Recall and restore require the rendered entry `version`. |
| `POST /ops/queue/pause` | Set `paused` to `true` or `false` |
| `POST /ops/queue/override` | Set `enabled` to bypass or resume scheduled opening hours |
| `POST /ops/queue/voice` | Toggle restaurant-wide announcements |
| `POST /ops/queue/announce` | Request `RECALL_ALL`, `UPCOMING`, or `BOTH` |
| `POST /ops/settings` | Save restaurant details, daily queue controls, or voice settings as owner or manager |

Forms use a session cookie and CSRF token. Staff routes derive the restaurant from the authenticated principal. The local demo supplies a request-scoped manager principal for the demo restaurant. Completing and calling the next serial is a single MongoDB transaction.

## WebSocket

The same-origin `/live` endpoint accepts `view=staff` with queue staff authentication, `view=tv&slug=...` for the display, and `view=queue&slug=...&key=...` for private tracking. The server sends a `refresh` signal after a committed change. Clients re-read their authorized view and use polling when disconnected.

For a committed call or recall, the same restaurant's TV subscriptions additionally receive a JSON frame such as `{"type":"queue-call","id":"a-random-event-id","serials":["15","16"]}`. A recall uses `queue-recall` and a new event ID. The frame contains only its type, ID, and the ordered serial numbers. Events are not replayed on reconnect, and the browser ignores repeated event IDs.
