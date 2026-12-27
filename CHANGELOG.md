# Changelog

Notable user-facing changes in each release. The full commit history is
on GitHub; CI turns the matching section here into the release notes
when a version is tagged.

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
