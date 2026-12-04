# ALLM Headroom

# ALLM Headroom is a private AI capacity monitor for Android. Its home-screen
panel shows remaining Claude (Anthropic) and Codex (OpenAI) subscription
headroom, reset horizons, and a live pace line. Tapping the panel opens the
Headroom app, with current capacity and locally retained capacity history.

It is fed by `agent-sub-usage` on bridge-host through a read-only authenticated
tailnet bridge. No provider credentials,
OAuth tokens, or server secrets ever reach the phone: the APK ships with no
baked-in secrets, and the bridge response carries only percentages and reset
times.

```
agent-sub-usage (server, OAuth creds stay here)
  └─ sub-usage-bridge  127.0.0.1:8378   ~/services/sub-usage-bridge/server.py
       └─ tailscale serve (WireGuard, tailnet-only, real TLS cert)
            └─ https://bridge.example.ts.net:8377/usage  + Bearer token
                 └─ widget (WorkManager, 15 min–3 h refresh set in Settings)
```

## Security boundary

- **Transport**: `tailscale serve` — listener exists only on the tailnet
  (WireGuard); a valid Let's Encrypt cert for `bridge.example.ts.net`
  terminates TLS. Nothing is exposed on public interfaces; the bridge itself
  binds `127.0.0.1:8378`.
- **AuthN**: static bearer token (`~/services/sub-usage-bridge/token`,
  0600), compared constant-time. On the phone it lives in app-private
  SharedPreferences and grants read-only usage percentages only.
- **Read-only**: GET only; the bridge subprocess-calls `agent-sub-usage` and
  never mutates anything. Response fields: per provider/window
  `remaining_percent`, `used_percent`, `resets_at`, `seconds_until_reset`,
  `available` + freshness metadata. Nothing else.
- The APK carries no secrets; it is published at
  `https://example.com/apks/allm-headroom-<version>.apk`.

## Freshness semantics (both sides)

Server (`/usage`): `fetched_at`/`age_seconds`/`stale` (age > 45 min) and
`fetch_error` when the newest probe failed but older data is served; HTTP 503
when there has never been data. Probe results are cached 5 min (`SUB_BRIDGE_TTL`)
and persist across restarts (`cache.json`).

Widget precedence: UNCONFIGURED → NO_DATA → **ERROR** (red dot, `offline · data
from HH:MM`, last fetch attempt failed, cached values stay visible) → **STALE**
(amber dot, `stale · data from HH:MM` or `stale since HH:MM`, server flagged
stale or our own last success is older than three refresh intervals — 45 min
at the default 15) → **FRESH** (green dot, `updated HH:MM`).

Rows carry the provider logomark (Anthropic terracotta / OpenAI white, bundled
vectors) on each group's first line. Every bridge window renders in bridge
order: available ones as a progress bar colored by remaining headroom (green
>30 %, amber 11–30 %, red ≤10 % — same bands as the percent text), unavailable
ones as explicit `no data` rows that keep their window label (the OpenAI probe
goes down intermittently; its 5h/week rows stay visible).

## Refresh cadence

WorkManager periodic fetch every **15 min** by default, 30 min / 1 h / 3 h in
Settings (network-constrained), plus `updatePeriodMillis=30 min` as system
backstop, plus **Refresh now** in Settings. Gear icon opens Settings.
Refresh now (and Save, and a widget being added) fetches at once with no
network constraint: Android counts CONNECTED only on a validated network, so a
bridge reachable on the tailnet from a network without internet validation was
never fetched. An unreachable bridge is shown as `offline`.

## Settings

One screen, opened from the launcher icon or the widget's gear. Windows at
least 600 dp wide (the Fold's inner screen) get two panes: settings left, live
status and a widget preview right (`res/layout-w600dp`). Narrower windows (the
cover screen) get one scrolling column.

- **Connection** — bridge URL (Paste / Use default / Clear) and bearer token
  (Show/Hide). **Test** reports `Connected · N usage windows · answered in
  N ms`, or the failure reason: timeout, DNS, refused, TLS, `HTTP 401 · bad
  token`, `HTTP 404 · not a Headroom bridge`, `HTTP 503 · no usage data yet`.
  **Save** validates the URL and persists both.
- **Refresh** — cadence choice and **Refresh now**.
- **Shown on widget** — per-provider switches and per-window checkboxes
  (windows listed from the last successful fetch).
- **Status** — fresh/stale/offline headline, last fetch and last success
  (clock + age), last error, server staleness, cadence and bridge host.
- **Widget preview** — the real widget renderer applied in-app.

## Install on the Fold 8

1. Tailscale app: connected (device `my-phone` on the tailnet).
2. Open `https://example.com/apks/allm-headroom-<version>.apk` in the
   browser and open the download.
3. Allow install-unknown-apps for the browser when prompted (sideload; signed
   with the project key in `keystore/`, so it installs over earlier versions).
4. Open **ALLM Headroom**: enter the bridge URL (prefilled if the build set one); paste the token
   (`cat ~/services/sub-usage-bridge/token` on bridge-host).
5. **Test** → expect `Connected` → **Save** → **Add widget to home screen**
   (or long-press home screen → Widgets → AI headroom).

## Product surfaces

- **Headroom panel** — a glanceable home-screen capacity instrument. Its pace
  line is computed locally from reset time and repaints every minute on a
  best-effort basis, independent of the 15-minute private-relay fetch.
- **Capacity view** — tap the panel to open the app. It shows current provider
  windows and a 30-day, device-local capacity history.
- **Threshold gradient** — capacity is calm above 30%, then moves from amber
  through orange to deeper red at 10%, 5%, and below. This is deliberately a
  gradient of urgency rather than a single abrupt warning state.
- **Claude week widget (0.4.0)**: a second, larger widget (5x3 on the Fold
  inner screen, resizable) for Anthropic only. It draws the current weekly
  window, from `resets_at` minus 7 days to the reset (no weekday is
  hardcoded): a dashed straight line from 0% at the window start to 100% at
  the reset, the cumulative weekly % curve, shading for over or under that
  pace, and one stacked bar per 24 h slice splitting that day's measured
  weekly % into Main (resident Ghost session), Workers (task subagents),
  Sentinels (Carol included), T3 Code and Alfred. The footer estimates the
  workers the remaining quota still pays for, Opus or Sonnet. The chart is a
  Canvas bitmap sized from the launcher's reported widget size. The app view
  lists each weekly window seen by the phone with its per-type totals.
  Data: `/usage/weekly` on the same bridge (see Server pieces). An older
  bridge answers 404 there; the weekly widget then says so and the original
  widget is unaffected.
- **Provider toggle (0.5.0)**: the capacity view and the full-screen week
  graph carry two logo buttons, Anthropic and OpenAI. The picked one sets
  what both views show: that provider's 5 hour and weekly windows (% used and
  left, reset date and time with a countdown), its plan and extra-usage
  credits, its capacity history, and its week graph (curve against even
  pace, per-day bars). The choice is stored and survives restarts. The Codex
  graph has no usage-type split: its bars are the measured daily delta.
  Data: `/usage/weekly/openai`.
- **Widget toggle (0.5.1)**: both home-screen widgets carry the same two
  logos (stacked left of the rows on the capacity widget, in the header of
  the week widget). Tapping one switches every widget and the app views to
  that provider through the shared `selected_provider` pref; tapping
  elsewhere still opens the app. The capacity widget shows only the picked
  provider's rows ("12% used · 88% left", reset time); the week widget shows
  its curve against even pace, % used and left, reset, and the 5 hour line.
  Legend and workers left stay Claude-only.

## Server pieces

- `~/.ghost/services/sub-usage-bridge/server.py`: stdlib-only bridge
  (env-tunable: `SUB_BRIDGE_PORT/HOST/TTL/STALE_AFTER/TOKEN_FILE/CACHE_FILE`,
  `SUB_USAGE_CMD`, `SUB_BRIDGE_WEEKLY_TTL`); full schema in its docstring.
- `/usage/weekly` (same token, same freshness fields plus `computed_at`):
  `weekly.py` splits each day's measured weekly % delta across the five usage
  types by list-price-weighted tokens from the token-consumption-journal
  store (Carol from sourcing.db `carol_run` while the journal misses her).
  The type mapping, Carol's line and prices live in `weekly-config.json`.
  Workers left = remaining % / per-worker % from `worker-costs.json`, which
  `calibrate.py` rewrites every Tuesday (`sub-usage-weekly-calibrate.timer`)
  from the median cost of completed task subagents over 14 days.
- `/usage/weekly/openai`: the same window, curve and day shape for Codex,
  built from the `openai_7d_*` columns of the 30-minute snapshot log and the
  bridge's own `weekly-points-openai.jsonl`. `/usage` also carries each
  provider's `plan` and `credits`.
- `~/.config/systemd/user/sub-usage-bridge.service` — enabled, running.
- Tailnet exposure (idempotent, survives reboots as tailscaled state):
  `sudo tailscale serve --bg --https=8377 http://127.0.0.1:8378`

## Build & test (server-side)

```
cd ~/src/allm-headroom
./gradlew :app:assembleRelease :app:testReleaseUnitTest   # APK + display-state tests
```
Optional prefilled bridge URL: `headroom.defaultUrl=https://...` in
`local.properties` (gitignored; a public build leaves it blank). SDK at
`~/android-sdk` (local.properties), AGP 8.13.2, Kotlin 2.2.21,
gradle 8.14.5 wrapper — same toolchain as fold8-pdf-reader. Release signing
uses `keystore/fold-usage-widget.jks` + `keystore/keystore.properties`
(gitignored, 0600; keep them or future updates need an uninstall/reinstall).
Output: `app/build/outputs/apk/release/app-release.apk`, stable copy
`allm-headroom-<version>.apk` at the project root.

Smoke-tested 2026-08-19 on the `fold8test` AVD (android-36): paired through the
real UI, pinned the widget, and drove all three states — fresh (green, live
percentages), stale (amber, values retained), offline (red, values retained) —
by pointing the widget at a stub bridge in matching modes. Bridge fresh/stale/
error/401 semantics verified with curl against real, cached-failing, and
never-succeeded instances.

versionCode 2 (2026-08-19, same 0.1.0 filename): provider logomarks, per-window
no-data rows, headroom-banded bar colors. Verified with the JVM display-state
suite (20 tests, incl. band boundaries) and an `aapt2 xmltree` check of the
compiled row layout; state-machine behavior above is unchanged.

versionCode 3 (2026-08-19, same 0.1.0 filename): provider marks now vertically
centered across a provider's whole row block (not just the group's first
line); the sub-usage-bridge systemd unit's PATH was missing `~/.bun/bin`,
which silently broke OpenAI's Codex probe — fixed and confirmed live; and each
available window now carries a linear-pace tick (`<scale>` + `<layer-list>`
drawable, driven by `RemoteViews.setInt(id, "setImageLevel", …)`, no pixel
math or API-level dependency) showing where remaining% would sit right now
under asi0's own straight-line rule (`100 * secondsUntilReset /
windowLengthSeconds`; 5h and 7-day window lengths, keyed by the bridge's
stable window id). 25 JVM tests (5 new, incl. pace boundaries and the
weekly/weekly-scoped duration mapping).

versionCode 7 / 0.3.1 (2026-10-18): the Headroom activity now uses a
no-action-bar theme and applies system-window insets, so its own heading sits
below the status bar instead of being covered by a framework title bar.
