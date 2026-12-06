# ARTEX Mobile

An unofficial Android client for [ARTEX](https://github.com/BaaRai/ARTEX), the
self-hosted, LLM-driven pentesting platform.

ARTEX ships a Next.js console on `:8787`. This app wraps that console in a real
Android app so you can drive an engagement from a phone: same UI, same session,
no desktop in the loop.

<p align="left">
  <img src="docs/screenshot.png" width="300" alt="ARTEX Mobile running a task view">
</p>

The same app, signed in to an ARTEX instance hosted **on the phone itself**
(no remote server in the loop):

<p align="left">
  <img src="docs/panel.png" width="300" alt="ARTEX panel served from the device">
</p>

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
# requirements: JDK 17, Android SDK (platform android-34+, build-tools), zip
export ANDROID_HOME=$HOME/android-sdk
./build.sh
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
```

It also probes the platform jar, because old `aapt2` builds cannot read the
resource table of the newest `android.jar` — the script picks the newest
installed platform that actually loads. This project was developed and built on
an ARM64 Android device.

## Running ARTEX itself on the same device

A phone can host the panel. The database is the only real obstacle, and it is a
kernel property, not a disk or CPU one:

- Android kernels are commonly built **without** `CONFIG_SYSVIPC` and without
  POSIX message queues. PostgreSQL then dies during `initdb` with
  `could not create shared memory segment: Function not implemented`
  (`shmget` → `ENOSYS`) — even as root, and even with a writable `/dev/shm`.
- Docker is unavailable too, so ARTEX runs with `ARTEX_SANDBOX=off` and
  `ARTEX_ALLOW_UNISOLATED=1`. That is a real degradation: agent Bash executes
  as the panel's own uid instead of in a disposable worker container.

Two working database routes:

**1. Remote PostgreSQL** (simplest, recommended): point the panel at a managed
instance and bind it to loopback.

```sh
ARTEX_PG_DSN='postgres://user:pass@host:5432/artex?sslmode=require' \
ARTEX_SANDBOX=off ARTEX_ALLOW_UNISOLATED=1 \
./artex -addr 127.0.0.1:8787
```

**2. PostgreSQL on the phone via PGlite** (no VM, no root): PGlite is
PostgreSQL compiled to WASM, so shared memory lives in its own heap and the
kernel is never asked for `shmget`. `@electric-sql/pglite-socket` exposes it
over the real wire protocol:

```sh
npm i @electric-sql/pglite @electric-sql/pglite-socket
# server.mjs: PGlite.create({dataDir}) + new PGLiteSocketServer({db, port: 5432, maxConnections: 16})
node server.mjs
```

Two details matter with that setup:

- The socket server multiplexes several client connections onto **one** backend
  session, so pgx's prepared-statement cache collides
  (`prepared statement "stmtcache_…" already exists`, SQLSTATE 42P05). Disable
  it in the DSN:
  `?statement_cache_capacity=0&default_query_exec_mode=simple_protocol`
- Keep the panel on `127.0.0.1`. Sandbox-off means anyone who can reach the
  port reaches an agent running with your uid. Reach it from a laptop with
  `ssh -L 8787:127.0.0.1:8787`, not by binding `0.0.0.0`.

On first start ARTEX prints a one-time setup token for `/setup`; the admin
username is `ARTEX`, and the password you set there is what this app uses.

## What this app is not

- Not affiliated with the ARTEX project or its authors.
- Not a security boundary. It is a browser. Anything the ARTEX console can do
  to you in Chrome, it can do here — including logging you into a server you
  should not trust.
- Not a replacement for the console on a desktop. Graph views and wide tables
  are much better on a big screen.

## License

MIT — see [LICENSE](LICENSE).
