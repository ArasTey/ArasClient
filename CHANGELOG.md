# Changelog

Notable user-facing changes in each release. The full commit history is
on GitHub; CI turns the matching section here into the release notes
when a version is tagged.

## 2.0.0

A major release: the Liquid Glass interface is rebuilt around a shared refracting wallpaper, the connect button becomes a single halo ring, Aether can register a WARP key before a profile is saved, and the networking, storage and process layers pick up every fix from the 1.9.8–1.9.10 work.

### New
- Liquid Glass 2.0: Glass mode paints one shared wallpaper behind every screen (custom background colours tint it) and every pane samples the pixels behind itself through an AGSL runtime shader on Android 13+: the rim refracts and magnifies the backdrop, RGB channels disperse at the refracting edge, frost is a pre-blurred copy, and a rim light and spring motion finish the material. Android 7–12 devices keep the blurred backdrop, tint and rim without the per-pixel shader. Glass and Normal now share the same rounded corners on cards, dialogs, menus, sheets and buttons
- Halo connect button: idle is a thin accent ring with a matching play glyph; connecting turns the ring into an amber track with a rotating arc and an amber play glyph (tapping again cancels); connected fills the ring with the running-green disc and a contrast-picked stop glyph. TV builds get a focus ring
- Aether key prompt: saving an Aether profile without a WARP key offers to register one with Cloudflare first, shows progress while the registration runs, and saves the profile once the key job ends; a failed renewal keeps the previous key. Entering Aether without a key also tries one silent background registration when VPN access is already granted, and the identity card keeps its manual control
- Pre-tunnel DNS bootstrap: proxy hostnames are resolved before the tunnel exists by racing strict DNS-over-HTTPS (POST over TLS to bare-IP providers, wire-validated answers) against the system resolver. Validated DoH answers win, system answers are accepted only after a grace period or when DoH fails, results are cached for their TTL, concurrency, retries, timeouts and reply sizes are bounded, and the cache is cleared on every session start, network change and core reload
- Profile editors are grouped under Server, Protocol, Stream security, Routing, Connection and Certificate section headers, and the custom config editor shows its live line count

### Improved
- Glass appearance and top bar: Glass Dark and Glass Light share one top bar geometry with the wordmark on the canvas, circular glass action buttons and a shared glass search field; the search toolbar and its query survive rotation and process death; server cards use unified matte/glass surfaces and standard corners in both modes; palette tokens were refreshed across themes
- Main screen and testing: Real Delay and Smart Connect run as independent lanes with their own jobs, trackers and request IDs; solo card pings run concurrently; Smart Connect only chooses a target and never reorders or removes profiles or writes shared delay results; finished probes patch every live tab; a failed probe clears its stale country flag; the subscription gauge's stop button cancels only its own Real Delay round; drag reorder persists the full cached list even while a search filter is active; the banner toggle follows what is actually visible
- Connection notification: throughput updates are re-posted through the foreground service so the system always sees the running service's notification, zero-speed proxy/direct lines stay while the screen is off, a failed stats query no longer stops later updates, and the notification uses immediate foreground-service behaviour
- Connection reliability: a core that stops itself now ends the whole session (VPN interface, notification and root routing rules) instead of leaving them behind; a failed core reload stops the service; a browser-dialer start/finish race is closed; daemon reachability trusts a definitive no-receiver answer and only falls back to the process table on timeout; standard delay and ping budgets cover the native probes so working profiles are no longer reported as `-`; service events queue in full instead of dropping bursts; Aether scanning accepts an old core's combined endpoint/acceptance line
- DNS and routing: the default remote DNS is the bare-IP `https://1.1.1.1/dns-query`; user DNS host entries accept IPv6 values, trim whitespace and drop incomplete entries; DNS server lists are trimmed and validated before use; IP literals are skipped during bootstrap; the compact `geoip-only-cn-private.dat` rewrite happens only when that file is installed and contains the requested code; per-app proxy in proxy mode stops with a reason when no installed app can be proxied instead of becoming a full-device VPN, and no longer lists ArasClient itself
- Root mode: SOCKS credentials with single quotes are escaped in the hev-socks5-tunnel YAML, and IPv6 DNS redirect rules target an IPv6 resolver instead of an IPv4 address that ip6tables rejects
- Formats and editors: Aether gateway fields are validated as IPv4/IPv6 with a port (and a two-hop tunnel requires both different endpoints); link query parsing keeps `=` inside values and bare flags; VLESS profiles always carry an explicit encryption value; Hysteria2 profiles always get the TLS block the core requires and Sing-box imports keep its server name and insecure flag; IKEv2 now requires Android 11 or newer
- Backup, export and assets: import files are read and copied with hard byte limits, oversized files are refused and partial targets removed, and the `.arasc` password buffer is cleared after use; export busy state clears when the file picker is dismissed; picked asset file names are reduced to one safe path component and invalid asset remarks are rejected; opening `.arasc` files works from providers that report a host
- Process and storage cleanup: deleting a profile clears its raw custom payload and export-protection record, and removing a subscription clears them for every member; starting a multi-hop chain rolls back helpers that already started when a later hop fails; stale Aether and Mieru reaping matches the full owner environment entry so a pid prefix never matches another process; process helpers fall back cleanly on Android 7
- Network handovers ignore loss and capability callbacks from a replaced network, keep the new upstream on make-before-break switches, and cancel a pending reload when the new network is lost

### Fixed
- ZIP extraction rejects path traversal entries, enforces entry count and total size limits, creates missing nested directories, and no longer removes an existing non-file target when archiving fails; WebDAV downloads and backup restore use the same bounded archive copy
- DNS-over-HTTPS replies are read with a hard 65,535-byte limit before buffering
- The QR scanner no longer binds the camera after its preview has been disposed
- WebDAV passwords and password settings dialogs are masked
- The quick-connect workflow flag is reset after a finished run, and the widget and quick-settings tile read session state consistently
- Version comparison in the update checker uses arbitrary-precision numbers so date-like version tags cannot overflow

### Under the hood
- Version 2.0.0 (2000)
- Updated `libpsiphon-tunnel-core.so` and `liblyrebird.so` to the Aether 2.5.4 release builds (same pinned commits `83aa73b9` and `fc105a03`, Go 1.26.12), refreshed the bundled Psiphon server list (published 2026-12-28, 428 servers) and pointed its source at the dual-stack S3 endpoint
- Added unit tests for bounded input, ZIP safety, daemon reachability, environment entry matching, asset file names, upstream network tracking, DNS bootstrap and wire validation, per-app proxy rules and view model, root-mode config and DNS rules, search scope, group selection and version comparison

## 1.9.7

Rebuilt the bundled xray core on patterniha xray-core v26.12.27 with fresh geo data.

### Under the hood
- Updated the xray core to patterniha v26.12.27 (`b3c9a4e4`, tagged `aras-core-26.12.27`) with ArasClient's AnyTLS, AmneziaWG (obfuscation + mimic packets), blackhole, sing-bridge and MASQUE patches carried over; this picks up upstream Decoy222 tuning (longer answer waits, adaptive TTL/RTT handling, safer connection closing), HTTPS-proxy fixes, a SOCKS UDP ASSOCIATE panic fix, XDRIVE cleanup and CLI fixes
- The AAR embeds FDeghy/Iran-v2ray-rules `202612271123` geoip/geosite data; the core CI now downloads the same geo assets directly instead of depending on a cache or a workflow-dispatch permission

## 1.9.6

Ported PattNG 2.4.7-P84 and 2.4.7-P85, refreshed the bundled cores, and rebuilt the app's look around a liquid-glass theme with custom and wallpaper-derived colours.

### New
- Glass theme: the app now has two rendering modes, Normal (the familiar Material surfaces) and Glass (liquid-glass panes built from NullUI's material presets, with AGSL runtime shaders on Android 13+ and solid-body fallbacks on older devices). Glass styles the top and bottom bars, group rail, server cards, editors, settings rows, dialogs, menus, sheets, snackbars and connect button, and adds press-scale feedback and spring selection transitions
- Theme chooser rebuilt around a mode and an appearance: each mode offers Dark, Light, Dynamic Dark, Dynamic Light and Custom. Dynamic follows Material You on Android 12+ and, on Android 7–11, derives a readable scheme from the wallpaper's palette (kept current when the wallpaper changes); Custom lets you pick the primary and background colours with HSV sliders, hex input or Reset, and the rest of the palette is derived to keep text and controls readable. All appearances work in both Normal and Glass modes, and existing theme choices migrate automatically
- The Theme screen now previews every mode, appearance, custom colour and column layout live instead of showing fixed captures
- Settings > Ping: when Fast Ping is selected, “Fetch location after fast ping” (on by default) follows a successful fast delay measurement with the usual exit-country and IP lookup and keeps the fast delay
- Hysteria2 Gecko support: pick the Gecko obfuscation type and its optional minimum and maximum packet sizes in the profile editor; `hysteria2://` links carry them both ways
- Aether's TLS fingerprints now include shuffled-extension variants (`chrome-shuffle`, `chrome-120-shuffle`, `firefox-shuffle`, `semi-python-shuffle`, `go-shuffle`) in the fingerprint picker and shared links. Plain fingerprints keep BoringSSL's one extension order with the server name first, and the Chrome fingerprint no longer requests server padding

### Improved
- Aether's MASQUE default SNI is now `chatgpt.com` instead of `www.cloudflare.com`, in the editor hints and in the default note
- TV and unified screens pick up PattNG's TV batches: focus rings on shared controls, Logcat's Update action, scanner image picking and camera fallback without a camera, and focusable About/Translators/Backup rows
- Server cards in the two-column layout keep their protocol chip on one line: the chip text, padding and corner shrink together when space is tight and ellipsize only at the minimum scale
- Long menu tile labels can wrap to two lines instead of being cut off in Glass mode

### Fixed
- Importing a link, QR code or shared text no longer replaces the default group's profiles, and a blank subscription ID is handled when appending profiles
- Switching subscription groups reuses cached profiles and invalidates the All group's order when a group is saved/edited; a cancelled test now flushes any results the service saved
- Routing: process-scoped rules are skipped when no UID can match, app-specific routing exceptions no longer leak into global DNS/LAN policy, failed rule imports and preset writes are reported without replacing the previous rules, conflicting edits are blocked during an import, and cancelled imports stop before touching storage
- Download URLs are validated before OkHttp requests are built, malformed URLs are rejected cleanly
- QR scanning: large images are sampled to limit memory use, camera frames are decoded through a reusable ZXing frame decoder, imports are preserved across activity recreation, and the scanner falls back to an external/front camera or image picking on devices without a camera
- Asset sources: saving an edited source now checks the storage write before removing the old download and leaves the editor open when the write fails; the old file is kept on failure
- Profile editor restore keeps unfinished outbound values, incompatible TCP/KCP headers reset when the transport changes, and Hysteria2's stale Gecko packet sizes are cleared when obfuscation changes
- Logcat keeps the displayed snapshot when a logcat command fails, reads/clears logs off the main thread, and exposes Update for TV
- Backup: archive creation runs off the main thread, failed WebDAV settings saves are reported without replacing the saved configuration, and WebDAV settings refresh after a restore
- The About licenses dialog and its scroll position survive activity recreation
- Psiphon exit countries are available in the Aether editor on a fresh install, and Psiphon data creation creates missing directories
- Custom themes: a mid-tone background such as `#808080` now gets dark ink with readable contrast instead of light ink at about 3.9:1, a primary that matches the background is lifted until it is visible, and secondary/tertiary colours stay in the chosen primary's hue instead of drifting to orange; the tinted palette now reaches Normal mode's accents, chips and rails as well as Material widgets
- Form fields, action buttons, notes, checkboxes and dialogs follow the active Glass palette on every screen instead of mixing stock Material surfaces with glass ones

### Under the hood
- Updated the xray core and bindings to patterniha xray-core v26.12.22 / AndroidLibXrayLite v26.12.23 (`15ae2f7b`, with 2dust's stats integration), keeping ArasClient's delay and egress probe; the AAR embeds FDeghy/Iran-v2ray-rules `202612251144` geoip/geosite data
- Updated Aether to 2.5.4 and `hev-socks5-tunnel` to 2.21.0 (rebuilt with ArasClient's package and emulated TLS)
- Refreshed the bundled Psiphon server list (published 2026-12-20, 426 servers) and updated the Mieru client binary to v3.41.0
- Added AndroidX Palette 1.0.0 for the wallpaper colour backport below Android 12
- Gradle wrapper bumped to 9.9.4

## 1.9.5

### New
- Psiphon's signed server list now ships inside the APK, so a fresh install has servers before it can download a list of its own. It can be refreshed from the Asset files screen like a geo file, and the build records when the bundled list was published so an upgrade replaces an older copy without touching a file the user picked
- The Psiphon carrier and the standalone Psiphon profile offer the exit countries their own server list actually contains, and let the fronting scan choose which of Psiphon's built-in CDN edge lists it tries. Clearing Psiphon data forgets the servers and lists it has learned
- The MASQUE SNI manager takes a handshake address (host:port), so names can be tested before the endpoint scan has put a gateway on the profile; the pair only steers the test and never changes what the profile connects to
- Profiles that dial through Xray, and the Aether exit node, offer PattNG's dial modes: the oob.0, oob.0,0 and ttl.10 presets, plus Decoy222, which sends a decoy TLS ClientHello (its SNI spoofing) before the real one. Share links carry the setting

### Improved
- The Aether editor's identity and advanced sections fold away, keeping the actions most profiles need within reach
- Aether 2.5.2 hands the HTTP/3 connection over on IPv6 gateways too, so a handshake helper works on both IP versions

### Fixed
- Importing a link, shared text or QR code no longer replaces the profiles of the default group: the imported profiles join them, and a subscription update still replaces its own

## 1.9.4-beta

### New
- Aether 2.5 core: HTTP/3 flow opener (Auto, STUN, QUIC v2 or Off), a handshake that goes through a helper abroad (a region or a socks5/http proxy), gool's NAT64 exit paths, and a switch that skips the system-root checks of the sign-in, bridge, API and DoH calls while the MASQUE gateway stays pinned
- Plain gool now carries WireGuard inside MASQUE, so it gains the MASQUE TLS, ECH, fingerprint and SNI settings; the older classic gool stays WireGuard inside WireGuard and keeps none of them
- The MASQUE SNI manager gains a Name list mode: send a comma-separated list and let the core choose among it during its scan, while AUTO still keeps the first name that passes a real-traffic test

### Improved
- The Aether editor now shows the core settings it used to carry only through links: route block/direct lists, upstream proxy, keepalive and startup/validation/reconnect timers, resource profile, SO_MARK, gateway TLS pinning, and Zero Trust with one sign-in method at a time

### Fixed
- Aether 2.5 settings survive import, editing and export without being dropped or duplicated
- NAT64 prefixes are canonicalised (uppercase, with /96 added) and unknown countries are refused before connecting

## 1.9.3-beta

### New
- Three DNS settings, matching PattNG: DNS Parallel Query queries the configured resolvers at once and uses the fastest answer, DNS Serve Stale keeps serving the last answer while an expired one is refreshed, and Validate Region checks that local DNS answers land in the region and falls back to remote DNS when they do not.

### Changed
- DNS Parallel Query no longer switches itself on when more than two resolvers are configured; it follows its own toggle and is off by default.

## 1.9.2

### New
- Aether 2.4 settings now survive import, editing and export instead of being dropped: Zero Trust enrolment, organization gateway, core route block/direct lists, upstream proxy, keepalive and startup/validation/reconnect timers, data-check and profile-retry switches, QUIC v2, gateway TLS pinning, resource profile and SO_MARK

### Fixed
- The Asset screen still pointed its geosite/geoip downloads at the inactive Iran rules source, so a fresh fetch could pull stale tables. It now defaults to FDeghy/Iran-v2ray-rules, and installs carrying a saved source that no longer exists are moved to it automatically.

## 1.9.1

### New
- Android TV support: the layout is scrolled back to a readable 960dp frame with overscan-safe margins, every control the D-pad can reach draws a focus ring, and each config carries a ⋮ button that opens share, edit and delete (the inline icons cannot be reached with a remote)
- Smart MASQUE SNI Manager for Aether: AUTO tries the SNI pool over a real tunnel and keeps the first name that passes, MANUAL and CUSTOM pin one name, and DEFAULT sends the core's own. The pool is editable device-wide, the choice is saved per profile, and a scan-and-test panel shows which names actually work

### Fixed
- 32-bit Android could not load the tunnel library: the daemon died with `dlopen failed: unknown reloc type 17`, the VPN key icon dropped, and the connect button spun forever. The library is rebuilt with emulated TLS, and a test plus a CI audit now reject a rebuild that brings the relocation back
- A core or tunnel that fails to start now reports the reason and clears the spinner instead of leaving a session that never connects; a core process that dies mid-connect is detected within seconds
- A failed or cancelled start no longer leaves the VPN interface or its key icon behind

### Under the hood
- Updated the xray core to patterniha v26.12.1: TLS record handling fix, HTTPUpgrade data-loss fix, uTLS fingerprint selection, and a batch of upstream security and stability fixes
- Geo data now comes from the maintained FDeghy/Iran-v2ray-rules fork
- Fixed MASQUE server-side forwarding so client TCP/UDP flows reach the dispatcher

## 1.9.0

### New
- Four app themes, picked during onboarding and switchable in Settings
- First-run coach-mark guide that spotlights the real controls instead of text pages
- Jalali (Persian) dates for subscription expiry

### Improved
- Subscription tab rail and two-column config cards rebuilt in the PattNG style
- Ping results are color-coded by delay; tap the stop icon to cancel a running test
- Bottom bar text shrinks to fit instead of truncating
- Unified corner radius across cards and bars; cleaner menus and insets
- Inter + Dastkhat typography

### Under the hood
- New xray core (patterniha v26.11.21) with Serverless-for-Iran v62 support
- Rebuilt native libraries: libaether 2.4.0 and the hev socks tunnel 2.20.0, with the JNI package-name fix and a hardened tun2socks start that can no longer kill the VPN process
- The whole release is now compiled and signed by GitHub Actions from pinned sources

## 1.8.97

### New
- Real disconnected ping: socket RTT to the server, not a guess
- IKEv2 CA certificate support and ikev2:// subscription import fixes

### Fixed
- Announcement banner hidden when a subscription carried both volume and time
- Announcement toggle showing the same state on and off
- "Used · Unlimited" display for subscriptions with total=0
