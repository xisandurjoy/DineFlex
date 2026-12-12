# DineFlex implementation status

Durbin Bangla's digital queue is powered by DineFlex. Queue is the staff landing page, alongside QR Code, TV Display, History, Reports, and Settings. The default demo profile provides loopback-only manager access without a staff account. Production uses existing staff authentication.

## Retained workflow

- Restaurant-specific QR registration and staff walk-ins, per-restaurant serials, and duplicate checks on active phone numbers.
- Private token-based tracking with live WebSocket refresh and polling fallback.
- Multiple simultaneous calls, FIFO or selected calls, recall, complete, skip, cancel, pause and resume.
- Public TV serials, a permission-aware Back link, persistent display and announcement languages, separate Bangla and English speaker tests, chime, volume and mute.
- Web Audio prioritizes 105 approved TTSMaker MP3s for Bangla tests, calls, recalls, repeats and upcoming serials, with per-clip gain adjustment. Bangla browser speech and the legacy WAV and clip index remain fallback options. [Legacy Bengali Voice compact model](https://huggingface.co/Hansda/bengali-voice-compact)
- Restaurant-specific TV settings, independent limits and intervals per serial, manual recall, repeat cancellation on resolution, and upcoming audio from the live queue. TV tabs save progress across refreshes and reconcile queue changes on reconnect. Bangla can label upcoming numbers with a short local cue.
- Queue history, basic restaurant settings, and owner, manager and receptionist sign-in.
- Authentication, CSRF, tenant scoping, and existing restrictions on queue access. Older queue records retain their original historical data and render as the corresponding current status.

## Removed in the queue-only cleanup

- `src/main/java/com/dineflex/dineflex/service/Tables.java`
- `src/main/java/com/dineflex/dineflex/model/DiningTable.java`
- `src/main/java/com/dineflex/dineflex/enums/Feature.java`
- `src/main/resources/templates/serial/tables.html`
- Table handlers, authorization routes, index initialization, navigation, dashboard count, translations, styles, and table-operation tests. Regression coverage verifies that old table URLs are blocked and the queue creates no table collection.

Earlier releases already removed seating recommendations, check-in workflows, dining sessions, menus, carts, orders, kitchen, billing, subscriptions, and advanced reporting. Java, Spring Boot, MongoDB, Spring Security, Thymeleaf, WebSocket, ZXing, and test dependencies are still used.

## Recovery

The workspace had no Git metadata. The [pre-queue-only source checkpoint](checkpoints/dineflex-before-queue-only-20261211-225233.zip) preserves the previous version outside the application build. Earlier retired source is available in the [original cleanup checkpoint](checkpoints/dineflex-before-cleanup-20261211-223153.zip). Local IntelliJ secrets were kept in place. The cleanup does not run an Atlas migration.

## Verification

### Deployment preparation

- Packaged the runnable JAR and passed 15 focused Java tests and 20 JavaScript tests. The deployment tests decoded the 1600 × 1600 QR, verified MongoDB health responses, and exercised the real WebSocket upgrade with TLS-proxy headers and same-origin checks.
- The production JAR bound to the supplied `PORT`, redirected anonymous management access to sign-in, and returned HTTP 503 for a disconnected MongoDB test endpoint. A headless browser rendered the bundled Bengali MP3 sample and English WAV from the running JAR.
- The Dockerfile and deployment instructions are in place. Docker execution and live Atlas connectivity were outside this pass because a container runtime and Atlas URI were unavailable locally.

### Final demo build

- Maven packaged the runnable JAR. All 24 applicable Java tests and all 20 JavaScript tests passed. The two MongoDB integration cases were skipped because a disposable test connection was unavailable. All 177 static template message keys were present in the three translation bundles.
- The packaged demo started on loopback and served its landing page without a login link. The smoke test disabled database initialization and seeding and used a disconnected local MongoDB endpoint. Live Atlas operations and physical mobile or TV playback remained outside this pass.
- Removed the unused dashboard view and 105 staged MP3 copies after comparing each file with its bundled recording. The production bundle, source batches, and earlier recovery checkpoints are retained.

- Repeat announcements: Maven `verify` passed seven Java tests, with the optional MongoDB workflow test skipped. All eleven TV JavaScript tests passed. Coverage includes settings binding and MongoDB mapping, independent repeat limits, recall, cancellation, refresh and reconnect, duplicate suppression, and English and offline Bangla upcoming announcements.
- TV label and speaker update: checked all 92 static template message keys against the three bundles. Maven `clean verify` passed five Java tests, with the optional MongoDB workflow test skipped. All seven Node tests passed. Windows Chrome decoded and played both WAVs and completed the simulated two-serial call and recall without overlap, duplication, or console errors.
- TV audio update: Maven `clean verify` passed five Java tests, including the TV locale and Back link checks. The optional MongoDB queue integration test was skipped in this run.
- All six Node tests passed for fullscreen navigation, audio activation, voice discovery, ordered calls and recalls, controls, refresh deduplication, recorded fallback, and WAV integrity.
- The packaged TV loaded against Atlas with initialization and seeding disabled. Chrome had no Bangla system voice and played the local speaker test, two simulated calls, and one recall in the expected order. The 390 px viewport, language persistence, and public Back destination were checked. Physical speaker output and native-voice pronunciation were outside this check.

### Queue-only release

- `clean verify` passed all five Java tests against a disposable MongoDB replica set. The integration test checks the exact six navigation links, denies former table routes, and verifies QR decoding, tenant isolation, private tracking, concurrent multi-call handling, recall, completion, pause and history.
- All three JavaScript tests passed for the TV's voice controls and announcement sequence using simulated audio devices.
- The packaged application started against the saved Atlas configuration. The existing owner signed in, the dashboard rendered, and the public TV API returned successfully. Database initialization and demo seeding were disabled for this read-only check.
- A packaged-app smoke test verified staff sign-in, two guest registrations, private tracking, simultaneous calls, WebSocket serial announcements, recall, and completion on the disposable replica set.
