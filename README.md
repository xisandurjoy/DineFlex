# Durbin Bangla Queue

Powered by DineFlex. Guests join by QR code and receive a private serial link. Staff manage the queue from one screen, and the public TV displays called and upcoming serials separately.

## Run the local demo

1. Open the Maven project in IntelliJ IDEA and select JDK 21. Add your current IP to the Atlas project IP access list. The Atlas user needs permission to read and write the selected database and manage its indexes.
2. Copy **DineFlex Atlas (template)** to a local run configuration. Set `MONGODB_URI` privately in that configuration to your Atlas connection string. `MONGODB_DATABASE` defaults to `dineflex`.
3. Run the configuration and open [Manage Queue](http://127.0.0.1:8080/ops/queue). Settings, Reports, and TV Display are available from the sidebar.

The default `demo` profile binds to `127.0.0.1:8080` and provides local manager access to the demo restaurant without a staff email or password. Atlas still requires its database connection credentials. On first startup, the demo creates the Durbin Bangla demo restaurant if it is missing. It creates no staff accounts.

To run the built JAR, set the same MongoDB environment variables in your shell and run:

```powershell
java -jar target/DineFlex-0.0.1-SNAPSHOT.jar
```

## Deploy a demo on Render Free

Create a **Web Service** using the repository root, **Docker** runtime, **Free** instance type, and `./Dockerfile`. Leave **Docker Command** blank and set **Health Check Path** to `/health`. The image binds to `0.0.0.0` and reads Render's `PORT` (normally `10000`). [Render Web Services](https://render.com/docs/web-services) · [Render health checks](https://render.com/docs/health-checks)

Set these variables in the Render service's **Environment** tab:

| Variable | Value |
| --- | --- |
| `MONGODB_URI` | Secret Atlas SRV connection string for a database user scoped to the demo database. |
| `MONGODB_DATABASE` | `dineflex_online_demo` |
| `APP_BASE_URL` | The service's actual HTTPS origin, for example `https://dineflex-durbin-demo.onrender.com`. Use the final hostname before printing QR codes. |
| `SPRING_PROFILES_ACTIVE` | `production` |
| `APP_LOCAL_DEMO_ACCESS` | `false` |
| `APP_DEMO_SEED` | `false` |
| `SESSION_COOKIE_SECURE` | `true` |
| `SERVER_FORWARD_HEADERS_STRATEGY` | `native` |

Leave `PORT`, `SERVER_ADDRESS`, and `JAVA_TOOL_OPTIONS` at their platform or image defaults. The image uses a 32 MiB initial heap, 192 MiB maximum heap, Serial GC, and up to 24 Tomcat request threads for the small instance. Run the one-time demo provisioning below against the isolated database before signing in online. Add the ranges from **Connect → Outbound** to the Atlas project IP access list. [Render outbound IP ranges](https://render.com/docs/outbound-ip-addresses) · [Atlas on Render](https://render.com/docs/connect-to-mongodb-atlas)

Use the same public HTTPS host for QR registration, TV, and staff pages. Render handles TLS, and the browser uses `wss://` on that host. The bundled MP3s are served from the same service. Free instances can sleep after 15 minutes of inactivity, so allow for a cold start during a demo. [Render WebSockets](https://render.com/docs/websocket) · [Render Free limitations](https://render.com/docs/free)

## Deploy with Docker

1. Choose a permanent HTTPS origin and a MongoDB Atlas database. Allow the hosting service's outbound IPs in Atlas and grant the application user access only to its database, including index management for first startup. Supply the connection string through the hosting service's secret settings.
2. Build the image with `docker build -t dineflex .`. On a single host with its own reverse proxy, run `docker run --env-file .env.production -p 127.0.0.1:8080:8080 dineflex` with `PORT=8080`. On managed hosting, let the platform supply `PORT` and route traffic to that container port. The image defaults to the production profile.
3. Terminate TLS at the public proxy and keep the app port private. Preserve the public host and forward `X-Forwarded-Proto: https`, `X-Forwarded-Host`, and `X-Forwarded-Port`, replacing incoming client copies of those headers. Enable HTTP WebSocket upgrades on `/live` and keep `Origin` intact. The app supports same-origin WSS on that public HTTPS domain. [Spring Boot proxy configuration](https://docs.spring.io/spring-boot/how-to/webserver.html) · [Browser WebSocket policy](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/connect-src)
4. Configure the service to probe `GET /health`. It returns HTTP 200 with `{"status":"UP"}` when MongoDB responds and 503 with `{"status":"DOWN"}` otherwise. Open `/ops/queue` with an existing staff account. Guest registration, private tracking, and TV remain public routes.

| Environment variable | Production value |
| --- | --- |
| `MONGODB_URI` | Required Atlas SRV connection string. Set privately. |
| `APP_BASE_URL` | Required public HTTPS origin, for example `https://queue.example.com`. Omit path, query, and fragment. |
| `MONGODB_DATABASE` | `dineflex` or the chosen Atlas database. |
| `PORT` | Platform-assigned port. Falls back to `SERVER_PORT`, then `8080`. |
| `SPRING_PROFILES_ACTIVE` | `production` (image default). |
| `SESSION_COOKIE_SECURE` | `true` (production default). |
| `APP_LOCAL_DEMO_ACCESS`, `APP_DEMO_SEED` | `false` (image defaults). |
| `SERVER_FORWARD_HEADERS_STRATEGY` | `native` for a trusted TLS proxy (production default). Use `none` for direct TLS. |

Local demo access remains password-free on loopback. For an online demo, deploy a separate instance with its own HTTPS hostname, an isolated Atlas database such as `dineflex_online_demo`, and a database user scoped to that database. If needed, provision demo accounts once from a local run against only that database with the `dev` profile, `APP_DEMO_SEED=true`, and private `APP_DEMO_EMAIL` and `APP_DEMO_PASSWORD` values. Run the hosted demo with the production profile and sign in with those accounts.

### Permanent registration QR

Set `APP_BASE_URL` before printing. In **QR Code**, choose **Download PNG** for a 1600 × 1600 image or **Print poster** for the Durbin Bangla registration sign. The QR links to `/r/{slug}/queue` on the configured host and stays valid across restarts and daily resets. Keep the public hostname and restaurant slug stable. Existing tracking tokens and paths remain valid. If you change domains, keep the old domain redirecting to the new host with paths intact. A link created with a loopback URL needs the public hostname to work on a guest's device.

## Run the queue

1. Open **QR Code** to view, download, or print the restaurant's registration QR. Guests can also open [the Durbin Bangla demo queue](http://127.0.0.1:8080/r/demo-riverstone/queue) directly.
2. Register a guest by QR or select **+ Add Customer** in Queue Management. Share the private tracking link only with that guest. Both methods use the same daily serial sequence. An active entry blocks another registration with the same normalized phone in that restaurant.
3. In **Queue**, select **Call Next** to call the earliest waiting serial, even while other serials are called. Use **Call** on a specific waiting group or select up to 50 waiting serials and choose **Call selected**. Group sizes appear on the staff screen.
4. In **Currently Called**, use **Complete** when a guest arrives or **Recall** to restart that serial's grace period. **Complete & Call Next** is in the called serial's three-dot menu. **Skip** and **Cancel** are visible on waiting and called serials. Guests and the public TV receive live updates.
5. Each new call or recall records its own timestamp and grace deadline. Owners and managers can set the grace period in **Settings**. When a deadline passes, staff decide whether to recall, skip, cancel, or complete the entry.
6. Use **Pause registration** to stop new registrations, including walk-ins. Existing entries remain actionable. **Completed** shows the most recent completed serials. **History** shows the 250 most recent ended serials, including skips and cancellations, and supports search within that list.

To scan from a phone without deployment, put it on the same Wi-Fi network as your PC, set `SERVER_ADDRESS=0.0.0.0`, and set `APP_BASE_URL` to your PC's LAN origin, such as `http://192.168.1.25:8080`. Restart, sign in with an existing staff account to generate the QR, and open the registration URL on the phone. Binding to the LAN disables password-free staff access.

### TV voice announcements

Owners and managers can use **Settings → Voice Announcement Settings** to save or reset each restaurant's announcement policy and test both languages. Defaults are Bangla, three announcements per serial including the first, a 30-second interval, the next two waiting serials, 80% volume, 0.9× speed, and a chime. **Repeat until resolved** replaces the count limit. A manual recall always requests playback, counts toward the total, and restarts that serial's interval.

Open **TV Display** and select **Enable Sound**. The TV checks the current queue before playing, prioritizes new calls and recalls, stops resolved serials, and speaks an upcoming list only when it differs from the last one announced. The same tab keeps its progress on refresh and reconnect. A new display establishes a baseline from the existing calls. Sound must be enabled again after a refresh. The collapsible TV panel contains local language, volume, and speaker tests. **Back** exits browser-managed fullscreen and returns authorized staff to Queue or guests to registration.

The TV prefers the approved TTSMaker Bangla recordings for speaker tests, calls, recalls, repeats and upcoming serials. The bundle contains all numbers from 0 to 99 and five reusable phrases. Longer serials and leading zeroes use digit-by-digit playback. The browser adjusts playback gain to even out the clip levels. Browser speech and the original Bangla clips remain fallback options. The legacy upcoming cue is by Titodutta via Lingua Libre under CC0. [Legacy cue source](https://commons.wikimedia.org/wiki/Special:EntityData/M92751352.json) · [Legacy Bengali Voice compact model](https://huggingface.co/Hansda/bengali-voice-compact)

**Test English** uses a built-in recording when Web Audio is available. English serial announcements depend on an English browser voice. The TV continues to show queue updates if audio is unavailable. Some browsers require a separate action to exit window-level fullscreen. [Browser voice availability](https://developer.mozilla.org/en-US/docs/Web/API/SpeechSynthesis/getVoices) · [Browser audio activation](https://developer.mozilla.org/en-US/docs/Web/API/Web_Audio_API/Best_practices)

## Scope and data

The active lifecycle is **Waiting → Called → Completed**, with **Skipped** and **Cancelled** as terminal alternatives. Existing restaurant activation and staff permissions still apply. Queues have no dependency on subscription, check-in, seating, tables, orders, or payments. Older checked-in records appear as waiting, seated records as completed, and no-shows as skipped. Their stored status and history are retained.

The staff workspace contains Queue, QR Code, TV Display, History, Reports, and Settings. Staff authorization uses the Owner, Manager, and Receptionist roles. Existing Atlas documents and collections remain in place.

In **Settings → Daily queue controls**, the owner or manager can choose the Asia/Dhaka reset time (midnight by default), set opening and closing hours, and optionally cap waiting groups. For overnight hours, set closing earlier than opening. Leaving both hours blank or setting them equal keeps registration open all day. Called groups are outside the waiting limit. Staff can bypass scheduled hours from **Queue**, while manual pause and the capacity limit still apply.

Each business day's first registration is **#1**. Unresolved entries carry over in arrival order with their original serial and tracking link. On upgrade, normal startup installs the unique restaurant/day/serial index before removing the old restaurant/serial index. Atlas records and existing tracking links stay intact.

## Queue reports

Staff can open **Reports** to filter by Asia/Dhaka business days, download an aggregate CSV, or print the current view. Status counts and rates describe the groups registered in the selected range. Wait times measure registration to first call for groups that have a recorded call. Older entries without a recorded registration source are counted separately. The report and export exclude customer contact details and tracking links.

## Build and tests

```powershell
.\mvnw.cmd clean verify
node --test src/test/js/tv-voice.test.mjs src/test/js/queue-tracking.test.mjs
```

Set `DINEFLEX_TEST_MONGODB_URI` only when testing with a disposable MongoDB replica set or separate Atlas test cluster. The optional integration tests create uniquely named databases and require permission to create collections and indexes there. Test databases are retained for inspection.

[Active HTTP and WebSocket interfaces](API.md) · [Implementation status](IMPLEMENTATION_STATUS.md)
