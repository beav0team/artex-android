# ARTEX Mobile

An unofficial Android client for [ARTEX](https://github.com/BaaRai/ARTEX), the
self-hosted, LLM-driven pentesting platform.

ARTEX ships a Next.js console on `:8787`. This app wraps that console in a real
Android app so you can drive an engagement from a phone: same UI, same session,
no desktop in the loop.

<p align="left">
  <img src="docs/setup-0.2.png" width="240" alt="First-run: connect to your ARTEX instance">
  <img src="docs/console-0.2.png" width="240" alt="ARTEX console inside the app, dark theme">
  <img src="docs/new-task-0.2.png" width="240" alt="Creating a task from the phone">
</p>

The console, task graph and findings are still ARTEX's own SPA — the app adds
the native shell around it: a first-run screen, a real toolbar, a themed error
state, and Android plumbing for uploads, downloads and the back button.

## What 0.2.0 adds

The 0.1.x app was a WebView with a stock action bar and a server-address dialog.
0.2.0 replaces that shell with a small, deliberate UI:

- **Native first-run screen** — server address with inline validation, example
  placeholder, `http://` assumed, and an `X` to cancel when you are only
  changing servers. It scrolls above the keyboard on small screens.
- **Custom toolbar** — back/forward aware of the SPA's history, page title and
  host, reload that becomes stop while loading, and an overflow menu with
  *Change server*, *Open in browser*, *Copy address* and *About*.
- **Honest failure state** — a full-screen "Can't reach the server" view with
  the host, the WebView error code, *Try again* and *Change server*. It replaces
  the raw Chromium error page.
- **Dark by construction** — `Theme.Material.NoActionBar` means dialogs, the
  SSL prompt, the file picker and the overflow menu stay dark even when the
  system is in light mode.
- **Edge-to-edge** — status/navigation bar and IME insets are handled on API
  30+; content never hides under the keyboard or the gesture bar.
- **Session and WebView state** — cookies are flushed, and the back/forward
  list is saved across process death, so Android reclaiming the app does not
  throw you back to the login screen.
- **Mobile WebView behaviour** — pinch zoom, a user-agent suffix
  (`ArtexMobile/0.2.0`), uploads restricted to the requested accept types, and
  downloads that carry the session cookie.
- **Adaptive icon** — including a monochrome layer for themed icons on
  Android 13+.

## Why a wrapper instead of a native UI

ARTEX's console is the product: the task graph, the exploration view, the
findings table with bound evidence, the interception approvals. Reimplementing
that natively means reimplementing a large SPA and its real-time activity
stream, and then keeping up with every upstream release. A WebView shell gives
you all of it, immediately and permanently in sync with your server, and adds
only the things a browser tab cannot do:

- **Installable app** with its own icon and no address bar.
- **Session that survives** — cookies are persisted and flushed, so you do not
  log in again every time Android reclaims the tab.
- **Back button** that walks the SPA's own history instead of closing the app.
- **File uploads** — `onShowFileChooser` is wired up, so attaching evidence or
  a wordlist to a task works.
- **Downloads** that go through `DownloadManager` with the session cookie
  attached, so exports and task archives do not 401.
- **Self-signed certificates** handled honestly: the app asks once, remembers
  the answer, and never silently ignores TLS errors.
- **Deep link for automation**: `--es artex_url http://host:8787` sets the
  server without typing, which is also how the app is tested.

## Requirements

- Android 8.0 (API 26) or newer.
- A reachable ARTEX server. It can be anywhere: a VPS, your laptop on the same
  LAN, or a phone-hosted panel with a remote PostgreSQL.

## Install

Download `artex-mobile-<version>.apk` from [Releases](../../releases) and open
it on the device (allow install from unknown sources). The APK is signed with a
development key — build your own if you want a stable signing identity.

On first launch the app asks for the server address:

```
http://192.168.1.10:8787
```

`host:port` without a scheme is accepted too. ARTEX binds `127.0.0.1` by
default, so a LAN instance needs `ARTEX_BIND_ADDR=0.0.0.0` in its `.env`, or a
tunnel:

```sh
ssh -L 8787:127.0.0.1:8787 user@your-server
```

## Build

No Gradle, no AndroidX, no dependencies — the build is a shell script.

```sh
# requirements: JDK 17+ (tested on 21), Android SDK (platform android-36,
# build-tools), zip
export ANDROID_HOME=$HOME/android-sdk
bash build.sh
# -> dist/artex-mobile-<version>.apk
```

The script runs `aapt2 → javac → d8 → zipalign → apksigner` and signs with
`.signing/dev.jks`, generated on first build. For a release you intend to
publish:

```sh
KEYSTORE=release.jks KS_ALIAS=artex KS_PASS=... KEY_PASS=... ./build.sh
```

### Building on ARM (phone, Raspberry Pi, ARM server)

Google ships `aapt2` and `zipalign` in build-tools as **x86_64 binaries only**,
so on ARM they die with `Exec format error`. `build.sh` detects this and falls
back to the distro equivalents, which are native:

```sh
Debian/Ubuntu: apt install aapt zipalign apksigner
Termux:        pkg install aapt d8 zip openjdk-21
```

It also probes the platform jar, because old `aapt2` builds cannot read the
resource table of the newest `android.jar` — the script picks the newest
installed platform that actually loads. This project was developed and built on
an ARM64 Android device.

## Running ARTEX itself on the same device

A phone can host the panel, and that is how the screenshots above were taken:
ARTEX 0.7.1, PostgreSQL 18.7 and this app on one Android 16 / arm64 device,
with no root.

**Termux PostgreSQL** (verified on Android 16):

```sh
pkg install postgresql
initdb -D ~/.artex-pg -U artex -A trust --encoding=UTF8 --locale=C
pg_ctl -D ~/.artex-pg \
  -o "-p 5433 -k $PREFIX/tmp -c listen_addresses=127.0.0.1" \
  -l ~/.artex-pg.log start
createdb -h 127.0.0.1 -p 5433 -U artex artex

ARTEX_PG_DSN='postgres://artex@127.0.0.1:5433/artex?sslmode=disable' \
ARTEX_SANDBOX=off ARTEX_ALLOW_UNISOLATED=1 \
./artex -addr 127.0.0.1:8787 -data "$PWD/data"
termux-wake-lock
```

On first start ARTEX prints a one-time setup token for `/setup`; the admin
username is `ARTEX`. Set the password there, then point this app at
`http://127.0.0.1:8787`.

Two details matter:

- **Isolation is degraded.** Termux cannot drop privileges without root, so
  agent Bash and file tools run with the panel's own uid. The console shows a
  red banner saying so; keep the panel on `127.0.0.1` and treat it as a test
  instance. Reach it from a laptop with `ssh -L 8787:127.0.0.1:8787`, not by
  binding `0.0.0.0`.
- **Older kernels may lack shared memory.** Android kernels are sometimes built
  without `CONFIG_SYSVIPC`, and then PostgreSQL dies during `initdb` with
  `could not create shared memory segment: Function not implemented`
  (`shmget` → `ENOSYS`). Use remote PostgreSQL or PGlite instead.

**Remote PostgreSQL** (simplest if the phone kernel is one of those): point the
panel at a managed instance and bind it to loopback.

```sh
ARTEX_PG_DSN='postgres://user:pass@host:5432/artex?sslmode=require' \
ARTEX_SANDBOX=off ARTEX_ALLOW_UNISOLATED=1 \
./artex -addr 127.0.0.1:8787
```

**PostgreSQL on the phone via PGlite** (no VM, no root): PGlite is PostgreSQL
compiled to WASM, so shared memory lives in its own heap and the kernel is
never asked for `shmget`. `@electric-sql/pglite-socket` exposes it over the
real wire protocol:

```sh
npm i @electric-sql/pglite @electric-sql/pglite-socket
# server.mjs: PGlite.create({dataDir}) + new PGLiteSocketServer({db, port: 5432, maxConnections: 16})
node server.mjs
```

The socket server multiplexes several client connections onto **one** backend
session, so pgx's prepared-statement cache collides (`prepared statement
"stmtcache_…" already exists`, SQLSTATE 42P05). Disable it in the DSN:

```
?statement_cache_capacity=0&default_query_exec_mode=simple_protocol
```

## What this app is not

- Not affiliated with the ARTEX project or its authors.
- Not a security boundary. It is a browser. Anything the ARTEX console can do
  to you in Chrome, it can do here — including logging you into a server you
  should not trust.
- Not a replacement for the console on a desktop. Graph views and wide tables
  are much better on a big screen.

## License

MIT — see [LICENSE](LICENSE).
