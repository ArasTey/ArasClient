package com.aras.client


object AppConfig {

    /** The application's package name. */
    const val ANG_PACKAGE = BuildConfig.APPLICATION_ID
    const val TAG = BuildConfig.APPLICATION_ID

    /** Directory names used in the app's file system. */
    const val DIR_ASSETS = "assets"

    const val WEBDAV_BACKUP_DIR = "backups"
    const val WEBDAV_BACKUP_FILE_NAME = "backup_ng.zip"

    /** Legacy configuration keys. */
    const val ANG_CONFIG = "ang_config"

    // Default subscription ID for ungrouped servers
    const val DEFAULT_SUBSCRIPTION_ID = "__default_subscription__"

    /** Preferences mapped to MMKV storage. */
    const val PREF_SNIFFING_ENABLED = "pref_sniffing_enabled"
    const val PREF_ROUTE_ONLY_ENABLED = "pref_route_only_enabled"
    const val PREF_PER_APP_PROXY = "pref_per_app_proxy"
    const val PREF_PER_APP_PROXY_SET = "pref_per_app_proxy_set"
    const val PREF_BYPASS_APPS = "pref_bypass_apps"
    const val PREF_LOCAL_DNS_ENABLED = "pref_local_dns_enabled"
    const val PREF_FAKE_DNS_ENABLED = "pref_fake_dns_enabled"
    const val PREF_APPEND_HTTP_PROXY = "pref_append_http_proxy"
    const val PREF_LOCAL_DNS_PORT = "pref_local_dns_port"
    const val PREF_VPN_DNS = "pref_vpn_dns"
    const val PREF_VPN_BYPASS_LAN = "pref_vpn_bypass_lan"
    const val PREF_VPN_INTERFACE_ADDRESS_CONFIG_INDEX = "pref_vpn_interface_address_config_index"
    const val PREF_VPN_MTU = "pref_vpn_mtu"
    const val PREF_ROUTING_DOMAIN_STRATEGY = "pref_routing_domain_strategy"
    const val PREF_ROUTING_RULESET = "pref_routing_ruleset"
    const val PREF_MUX_ENABLED = "pref_mux_enabled"
    const val PREF_MUX_CONCURRENCY = "pref_mux_concurrency"
    const val PREF_MUX_XUDP_CONCURRENCY = "pref_mux_xudp_concurrency"
    const val PREF_MUX_XUDP_QUIC = "pref_mux_xudp_quic"
    const val PREF_FRAGMENT_ENABLED = "pref_fragment_enabled"
    const val PREF_FRAGMENT_PACKETS = "pref_fragment_packets"
    const val PREF_FRAGMENT_LENGTH = "pref_fragment_length"
    const val PREF_FRAGMENT_INTERVAL = "pref_fragment_interval"
    const val PREF_FRAGMENT_MAXSPLIT = "pref_fragment_maxsplit"
    const val PREF_OBSERVATORY_LEAST_PING_INTERVAL = "pref_observatory_least_ping_interval"
    const val PREF_OBSERVATORY_LEAST_LOAD_INTERVAL = "pref_observatory_least_load_interval"
    const val PREF_OBSERVATORY_LEAST_LOAD_METHOD = "pref_observatory_least_load_method"
    const val PREF_OBSERVATORY_LEAST_LOAD_SAMPLING = "pref_observatory_least_load_sampling"
    const val PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT = "pref_observatory_least_load_timeout"
    const val SUBSCRIPTION_UPDATE_TASK_NAME = "subscription_updater"
    const val SUBSCRIPTION_MIN_INTERVAL_MINUTES = 15L
    const val PREF_SPEED_ENABLED = "pref_speed_enabled"
    const val PREF_CONFIRM_REMOVE = "pref_confirm_remove"
    const val PREF_DOUBLE_COLUMN_DISPLAY = "pref_double_column_display"
    const val PREF_GROUP_ALL_DISPLAY = "pref_group_all_display"
    const val PREF_LANGUAGE = "pref_language"
    const val PREF_APP_LOCALE_MIGRATED = "pref_app_locale_migrated"
    const val PREF_APP_THEME = "pref_app_theme"
    const val PREF_THEME_CUSTOM_PRIMARY = "pref_theme_custom_primary"
    const val PREF_THEME_CUSTOM_BACKGROUND = "pref_theme_custom_background"
    const val PREF_IPV6_ENABLED = "pref_ipv6_enabled"

    /**
     * The VPN interface takes IPv6 unless the user says otherwise: apps under the VPN use
     * both families, and an interface without the address leaves IPv6 running around the
     * VPN. Where the kernel refuses the address the interface still starts, on IPv4 alone.
     */
    const val DEFAULT_IPV6_ENABLED = true
    const val DEFAULT_PREFER_IPV6 = true
    const val DEFAULT_FAKE_DNS_ENABLED = true
    const val DEFAULT_LOCAL_DNS_ENABLED = true

    const val PREF_PREFER_IPV6 = "pref_prefer_ipv6"
    const val PREF_PROXY_SHARING = "pref_proxy_sharing_enabled"
    const val PREF_ENABLE_LOCAL_PROXY = "pref_enable_local_proxy"
    const val PREF_SOCKS_PORT = "pref_socks_port"
    const val PREF_DYNAMIC_SOCKS_PORT = "pref_dynamic_socks_port"
    const val PREF_SOCKS_USERNAME = "pref_socks_username"
    const val PREF_SOCKS_PASSWORD = "pref_socks_password"
    const val PREF_SOCKS_ENABLE_UDP = "pref_socks_enable_udp"
    const val PREF_REMOTE_DNS = "pref_remote_dns"
    const val PREF_DOMESTIC_DNS = "pref_domestic_dns"
    const val PREF_DNS_PARALLEL_QUERY = "pref_dns_parallel_query"
    const val PREF_DNS_SERVE_STALE = "pref_dns_serve_stale"
    const val PREF_DNS_VALIDATE_REGION = "pref_dns_validate_region"
    const val PREF_DNS_HOSTS = "pref_dns_hosts"
    const val PREF_DELAY_TEST_URL = "pref_delay_test_url"
    const val PREF_IP_API_URL = "pref_ip_api_url"
    const val PREF_LOGLEVEL = "pref_core_loglevel"
    const val PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD = "pref_outbound_domain_resolve_method"
    const val PREF_MODE = "pref_mode"
    const val PREF_ROOT_MODE_ENABLE = "pref_root_mode_enabled"
    const val PREF_ROOT_LAN_SHARING = "pref_root_lan_sharing"
    const val PREF_IS_BOOTED = "pref_is_booted"
    const val PREF_CHECK_UPDATE_PRE_RELEASE = "pref_check_update_pre_release"
    const val PREF_GEO_FILES_SOURCES = "pref_geo_files_sources"
    const val PREF_MASQUE_SNI_LIST = "pref_masque_sni_list"
    /** The host:port the SNI tests handshake to, in place of the profile's gateway. */
    const val PREF_MASQUE_SNI_HANDSHAKE = "pref_masque_sni_handshake"
    const val PREF_USE_HEV_TUNNEL = "pref_use_hev_tunnel_v2"
    const val PREF_HEV_TUNNEL_LOGLEVEL = "pref_hev_tunnel_loglevel"
    const val PREF_HEV_TUNNEL_RW_TIMEOUT = "pref_hev_tunnel_rw_timeout_v2"
    const val PREF_UPDATE_SUBSCRIPTION = "pref_update_subscription"
    const val PREF_AUTO_TEST_AFTER_UPDATE_SUBSCRIPTION = "pref_auto_test_after_update_subscription"
    const val PREF_AUTO_REMOVE_INVALID_AFTER_TEST = "pref_auto_remove_invalid_after_test"
    const val PREF_AUTO_SORT_AFTER_TEST = "pref_auto_sort_after_test"
    const val PREF_AUTO_SCROLL_TO_TOP = "pref_auto_scroll_to_top"
    const val PREF_SHOW_DELAY_CHIPS = "pref_show_delay_chips"
    const val PREF_SHOW_SMART_CONNECT = "pref_show_smart_connect"
    const val PREF_AUTO_CONNECT_FASTEST = "pref_auto_connect_fastest"
    const val PREF_QUICK_SETTINGS_TILES_INFO_SHOWN = "pref_quick_settings_tiles_info_shown"
    const val PREF_QUICK_CONNECT_RUNNING = "pref_quick_connect_running"

    /**
     * Written by the daemon when the core starts and cleared when the session ends,
     * including a core that stops itself. The tile reads it instead of trusting the
     * state SystemUI last stored, which survives the daemon that set it.
     */
    const val PREF_SESSION_RUNNING = "pref_session_running"
    /** Marks that the running session is a platform IKEv2 tunnel, not the Xray core. */
    const val PREF_IKEV2_SESSION_RUNNING = "pref_ikev2_session_running"
    const val PREF_ARASC_PROTECTED_GUIDS = "pref_arasc_protected_guids"
    const val PREF_SHOW_SUB_INFO = "pref_show_sub_info"
    const val PREF_SHOW_SUB_ANNOUNCEMENT = "pref_show_sub_announcement"
    const val PREF_FREE_SUB_ENABLED = "pref_free_sub_enabled"
    const val PREF_FREE_SYNC_LAST_ATTEMPT = "pref_free_sync_last_attempt"
    const val PREF_FREE_SYNC_LAST_URL = "pref_free_sync_last_url"
    const val PREF_GEOIP_LAST_REFRESH = "pref_geoip_last_refresh"
    const val PREF_SHOW_FREE_SUB = "pref_show_free_sub"
    const val PREF_FREE_TRASH_ITEMS = "pref_free_trash_items"
    const val PREF_FREE_TRASH_IDS = "pref_free_trash_ids"

    /** Reserved guid of the built-in Free group — cannot be edited or deleted. */
    const val FREE_SUB_GUID = "aras_free_sub_builtin"
    const val FREE_SUB_URL = "https://raw.githubusercontent.com/ArasTey/ArasClient/main/free/free_sub.txt"
    const val PREF_REAL_PING_CONCURRENCY = "pref_real_ping_concurrency"
    const val PREF_PING_MODE = "pref_ping_mode"
    const val PREF_PING_FAST_LOCATION = "pref_ping_fast_location"

    /** Cache keys. */
    const val CACHE_SUBSCRIPTION_ID = "cache_subscription_id"

    /** Protocol identifiers. */
    const val PROTOCOL_FREEDOM = "freedom"

    /** Broadcast actions. */
    const val BROADCAST_ACTION_SERVICE = "$ANG_PACKAGE.action.service"
    const val BROADCAST_ACTION_ACTIVITY = "$ANG_PACKAGE.action.activity"
    const val BROADCAST_ACTION_WIDGET_CLICK = "$ANG_PACKAGE.action.widget.click"

    /**
     * The only non-platform intent the exported IkeV2Service accepts: the service is
     * reachable by other apps because the platform delivers VPN events to it, so the
     * app's own start intents carry this action and anything else is ignored.
     */
    const val ACTION_IKEV2_SERVICE_START = "$ANG_PACKAGE.action.ikev2.start"

    /** Tasker extras. */
    const val TASKER_EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val TASKER_EXTRA_STRING_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val TASKER_EXTRA_BUNDLE_SWITCH = "tasker_extra_bundle_switch"
    const val TASKER_EXTRA_BUNDLE_GUID = "tasker_extra_bundle_guid"
    const val TASKER_DEFAULT_GUID = "Default"

    /** Tags for different proxy modes. */
    const val TAG_PROXY = "proxy"
    const val TAG_DIRECT = "direct"
    const val TAG_BLOCKED = "block"
    const val TAG_EXIT_NODE = "exit-node"
    const val TAG_EXIT_NODE_INBOUND = "exit-node-in"
    /** The SOCKS inbound the Aether exit node serves on: aetherPort + this. */
    const val AETHER_EXIT_IN_PORT_OFFSET = 5
    const val TAG_FRAGMENT = "fragment"
    const val TAG_DNS = "dns-module"
    const val TAG_DOMESTIC_DNS = "domestic-dns"
    const val TAG_BALANCER = "balancer-main"
    const val TAG_BALANCER_PRE = "balancer"

    /** Network-related constants. */
    const val UPLINK = "uplink"
    const val DOWNLINK = "downlink"

    /** URLs for various resources. */
    const val GITHUB_URL = "https://github.com"
    const val GITHUB_RAW_URL = "https://raw.githubusercontent.com"
    const val GITHUB_DOWNLOAD_URL = "$GITHUB_URL/%s/releases/latest/download"
    const val ANDROID_PACKAGE_NAME_LIST_URL = "$GITHUB_RAW_URL/ArasTey/ArasClient/main/list/proxy.txt"
    const val APP_URL = "$GITHUB_URL/ArasTey"
    const val APP_API_URL = "https://api.github.com/repos/ArasTey/ArasClient/releases"
    const val APP_RELEASES_URL = "$GITHUB_URL/ArasTey/ArasClient/releases"
    const val APP_RELEASES_ATOM_URL = "$APP_RELEASES_URL.atom"
    const val APP_ISSUES_URL = "$APP_URL/ArasClient/issues"
    const val APP_WIKI_MODE = "$APP_URL/wiki/Mode"
    const val APP_PRIVACY_POLICY = "$GITHUB_RAW_URL/ArasTey/ArasClient/main/CR.md"
    const val APP_PROMOTION_URL = "aHR0cHM6Ly85LjIzNDQ1Ni54eXovYWJjLmh0bWw="
    const val TG_CHANNEL_URL = "https://t.me/imArasTey"
    const val DELAY_TEST_URL = "https://www.gstatic.com/generate_204"
    const val DELAY_TEST_URL2 = "https://www.google.com/generate_204"
    const val PING_MODE_STANDARD = "standard"
    const val PING_MODE_FAST = "fast"
    const val DEFAULT_PING_MODE = PING_MODE_STANDARD
    /** Fast-mode budget: a TCP pre-check plus one native batch delay. */
    const val PING_TIMEOUT_MS = 5000L
    /**
     * Standard mode must not cut off a native call before it finishes: the native
     * delay probe allows 12 s, and the `...WithInfo` call follows it with a 15 s
     * egress lookup. A shorter Kotlin deadline discards a delay that was already
     * measured and reports a working profile as "-".
     */
    const val STANDARD_DELAY_TIMEOUT_MS = 14_000L
    const val STANDARD_PING_TIMEOUT_MS = 30_000L
    const val OBSERVATORY_LEAST_PING_INTERVAL = "5s"
    const val OBSERVATORY_LEAST_PING_INTERVAL_OLD_DEFAULT = "3m"
    const val OBSERVATORY_LEAST_LOAD_INTERVAL = "5m"
    const val OBSERVATORY_LEAST_LOAD_METHOD = "HEAD"
    const val OBSERVATORY_LEAST_LOAD_SAMPLING = "2"
    const val OBSERVATORY_LEAST_LOAD_TIMEOUT = "30s"

    //    const val IP_API_URL = "https://speed.cloudflare.com/meta"
    const val IP_API_URL = "https://api.ip.sb/geoip"

    /** DNS server addresses. */
    const val DNS_PROXY = "https://1.1.1.1/dns-query"
    const val DNS_DIRECT = "223.5.5.5"
    const val DNS_VPN = "1.1.1.1"
    const val GEOSITE_PRIVATE = "geosite:private"
    const val GEOSITE_CN = "geosite:cn"
    const val GEOIP_PRIVATE = "geoip:private"
    const val GEOIP_CN = "geoip:cn"

    /** Geo data file names. */
    const val GEOSITE_DAT = "geosite.dat"
    const val GEOIP_DAT = "geoip.dat"
    const val GEOIP_ONLY_CN_PRIVATE_DAT = "geoip-only-cn-private.dat"
    const val GEOIP_ONLY_CN_PRIVATE_URL = "$GITHUB_RAW_URL/Loyalsoldier/geoip/release/$GEOIP_ONLY_CN_PRIVATE_DAT"

    /**
     * Psiphon's signed server list, shipped in the APK and replaceable from the
     * Asset files screen, beside the geo files. [PSIPHON_SERVERS_STAMP] records
     * when the bundled list was published, so an upgrade can replace an older
     * copy without touching a list the user picked or downloaded.
     */
    const val PSIPHON_SERVERS_DAT = "psiphon_servers.dat"
    const val PSIPHON_SERVERS_STAMP = "psiphon_servers.stamp"
    const val PSIPHON_SERVERS_URL = "https://s3.dualstack.us-east-1.amazonaws.com/psiphon/web/mjr4-p23r-puwl/server_list_compressed"

    /** Ports and addresses for various services. */
    const val PORT_LOCAL_DNS = "10853"
    const val PORT_SOCKS = "10808"
    const val WIREGUARD_LOCAL_ADDRESS_V4 = "172.16.0.2/32"
    const val WIREGUARD_LOCAL_ADDRESS_V6 = "2606:4700:110:8f81:d551:a0:532e:a2b3/128"
    const val WIREGUARD_LOCAL_MTU = "1420"
    const val LOOPBACK = "127.0.0.1"

    /** Message constants for communication. */
    const val MSG_REGISTER_CLIENT = 1
    const val MSG_STATE_RUNNING = 11
    const val MSG_STATE_NOT_RUNNING = 12
    const val MSG_UNREGISTER_CLIENT = 2
    const val MSG_STATE_START = 3
    const val MSG_STATE_START_SUCCESS = 31
    const val MSG_STATE_START_FAILURE = 32
    const val MSG_STATE_STOP = 4
    const val MSG_STATE_STOP_SUCCESS = 41
    const val MSG_STATE_RESTART = 5
    /**
     * Ordered liveness probe: the daemon's message receiver answers with
     * [android.app.Activity.RESULT_OK] while its process is alive. No answer means the
     * daemon died, so the UI must not keep waiting on a start it will never hear about.
     */
    const val MSG_STATE_PROBE = 13
    const val MSG_MEASURE_DELAY = 6
    const val MSG_MEASURE_DELAY_RESULT = 61
    const val MSG_MEASURE_CONFIG_START = 7
    const val MSG_MEASURE_CONFIG_CANCEL = 71
    const val MSG_MEASURE_CONFIG_SUCCESS = 72
    const val MSG_MEASURE_CONFIG_NOTIFY = 73
    const val MSG_MEASURE_CONFIG_FINISH = 74

    const val MSG_SUB_UPDATE_START = 8
    const val MSG_SUB_UPDATE_CANCEL = 81

    const val MSG_QUICK_CONNECT_START = 9
    const val MSG_QUICK_CONNECT_STARTED = 90
    const val MSG_QUICK_CONNECT_PROGRESS = 91
    const val MSG_QUICK_CONNECT_SUCCESS = 92
    const val MSG_QUICK_CONNECT_FAILURE = 93
    const val MSG_ROOT_SETUP_SUCCESS = 14
    const val MSG_ROOT_SETUP_FAILURE = 15

    /** Notification channel IDs and names. */
    // Use a new ID because Android does not let an app raise an existing channel's importance.
    const val RAY_NG_CHANNEL_ID = "CORE_M_CH_ID_V2"
    const val RAY_NG_CHANNEL_NAME = "Core Background Service"

    /** Protocols Scheme **/
    const val VMESS = "vmess://"
    const val CUSTOM = ""
    const val SHADOWSOCKS = "ss://"
    const val SOCKS = "socks://"
    const val SOCKS4 = "socks4://"
    const val SOCKS5 = "socks5://"
    const val HTTP = "http://"
    const val VLESS = "vless://"
    const val TROJAN = "trojan://"
    const val WIREGUARD = "wireguard://"
    const val TUIC = "tuic://"
    const val HYSTERIA = "hysteria://"
    const val HYSTERIA2 = "hysteria2://"
    const val HY2 = "hy2://"
    const val ANYTLS = "anytls://"
    const val AMNEZIAWG = "awg://"
    // Available in the bundled core (patterniha 26.9.27+). These are import-only:
    // there is no "Add manually" editor for them, they arrive via link or .arasc.
    const val MASQUE = "masque://"
    const val AETHER = "aether://"
    const val MIERU = "mieru://"
    // Psiphon and Tor on their own, no Aether tunnel around them: the bundled core
    // runs the carrier alone (--psiphon-only, --tor-only) and the app dials its
    // loopback listener.
    const val PSIPHON = "psiphon://"
    const val TOR = "tor://"
    // IKEv2 (IPsec) via the platform's own VPN engine: the app never runs IKE itself,
    // it provisions an Ikev2VpnProfile and the system builds the tunnel.
    const val IKEV2 = "ikev2://"
    const val ARASFMTS = "xrayn://"

    /** Where the aether core is published; the app fetches its own Android build from here. */
    const val AETHER_URL = "https://github.com/CluvexStudio/aether"

    /** The loopback port an aether core listens on unless the profile says otherwise. */
    const val PORT_AETHER_SOCKS = "10819"

    /** The loopback port a mieru client listens on unless the profile says otherwise. */
    const val PORT_MIERU_SOCKS = "10820"

    /** Where the mieru client is published; the app takes its own Android build. */
    const val MIERU_URL = "https://github.com/enfein/mieru"

    /** Give a good name to this, IDK*/
    const val VPN = "VPN"
    const val VPN_MTU = 1500

    /** Root (system-wide) mode runtime constants. */
    const val ROOT_RUNTIME_DIR = "sys_cache"
    const val ROOT_IPTABLES_CHAIN = "CORE_FILTER"
    const val ROOT_FWMARK = 255            // defensive RETURN tag; hev's only upstream socket is loopback (already bypassed)
    const val ROOT_MARK_ROUTE = 1          // packets we want pushed into the tun device
    const val ROOT_ROUTE_TABLE = 2024
    const val ROOT_RULE_PRIORITY = 1000
    const val ROOT_TUN_NAME = "utun7788"
    const val ROOT_TUN_ADDR_V4 = "198.18.0.1/15"
    const val ROOT_TUN_ADDR_V6 = "fdfe:dcba:9876::1/64"

    // hev-socks5-tunnel run as a standalone root binary (reuses the same project already
    // bundled for the VPN hev path; distinct filename from the JNI lib to avoid collision).
    const val ROOT_TUN2SOCKS_BIN = "libhevsockstun.so"
    const val ROOT_FWD_CHAIN = "CORE_FWD"   // FORWARD chain for LAN/tethering sharing
    const val ROOT_DNS_CHAIN = "CORE_DNS"   // nat chain for tethered-client DNS DNAT
    const val ROOT_V6_CHAIN = "CORE6_FILTER"       // ip6tables filter/OUTPUT chain: blackhole native IPv6 when it isn't tunneled
    const val ROOT_V6_FWD_CHAIN = "CORE6_FWD" // ip6tables FORWARD chain: route or reject tethered clients' native IPv6
    const val ROOT_V6_PRE_CHAIN = "CORE6_PRE" // ip6tables mangle/PREROUTING chain: mark forwarded clients' IPv6 into the tun
    const val ROOT_DNS_OUT_CHAIN = "CORE_DNS_OUT" // nat OUTPUT chain: DNAT the device's own DNS away from private resolvers
    const val ROOT_LAN_DNS = "1.1.1.1"          // fallback resolver for tethered clients when no plain-IPv4 DNS is configured
    const val ROOT_LAN_DNS_V6 = "2606:4700:4700::1111" // IPv6 counterpart: ip6tables DNAT only accepts an IPv6 target
    const val ROOT_OOM_SCORE = "-1000"          // oom_score_adj that makes the LMK never kill us

    /** hev-sock5-tunnel read-write-timeout value */
    const val HEVTUN_RW_TIMEOUT = "300,60"

    // Google API rule constants
    const val GOOGLEAPIS_CN_DOMAIN = "domain:googleapis.cn"
    const val GOOGLEAPIS_COM_DOMAIN = "googleapis.com"

    // Android Private DNS constants
    const val DNS_ALIDNS_DOMAIN = "dns.alidns.com"
    const val DNS_CISCO_SSE_DOMAIN = "dns.sse.cisco.com"
    const val DNS_CISCO_UMBRELLA_DOMAIN = "dns.umbrella.com"
    const val DNS_CLOUDFLARE_ONE_DOMAIN = "one.one.one.one"
    const val DNS_CLOUDFLARE_ONEDOT_DNS_DOMAIN = "1dot1dot1dot1.cloudflare-dns.com"
    const val DNS_CLOUDFLARE_DNS_COM_DOMAIN = "dns.cloudflare.com"
    const val DNS_CLOUDFLARE_DNS_DOMAIN = "cloudflare-dns.com"
    const val DNS_CLOUDFLARE_WARP_DOMAIN = "engage.cloudflareclient.com"
    const val DNS_DNSPOD_DOH_DOMAIN = "doh.pub"
    const val DNS_DNSPOD_DOT_DOMAIN = "dot.pub"
    const val DNS_GOOGLE_DOMAIN = "dns.google"
    const val DNS_QUAD9_DOMAIN = "dns.quad9.net"
    const val DNS_SB_DOMAIN = "dns.sb"
    const val DNS_YANDEX_DOMAIN = "common.dot.dns.yandex.net"

    const val DEFAULT_PORT = 443
    const val DEFAULT_SECURITY = "auto"
    const val DEFAULT_LEVEL = 8
    const val DEFAULT_NETWORK = "tcp"
    const val TLS = "tls"
    const val REALITY = "reality"
    const val HEADER_TYPE_HTTP = "http"

    const val UNIDENTIFIED_PACKAGE = "__unknown_app__"

    val DNS_ALIDNS_ADDRESSES = arrayListOf("223.5.5.5", "223.6.6.6", "2400:3200::1", "2400:3200:baba::1")
    val DNS_CISCO_SSE_ADDRESSES = arrayListOf("208.67.220.220", "208.67.222.222", "2620:119:35::35", "2620:119:53::53")
    val DNS_CISCO_UMBRELLA_ADDRESSES = arrayListOf("208.67.220.220", "208.67.222.222", "2620:119:35::35", "2620:119:53::53")
    val DNS_CLOUDFLARE_ONE_ADDRESSES = arrayListOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
    val DNS_CLOUDFLARE_ONEDOT_DNS_ADDRESSES = arrayListOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
    val DNS_CLOUDFLARE_DNS_COM_ADDRESSES = arrayListOf("162.159.61.8", "172.64.41.8", "2a06:98c1:52::8", "2803:f800:53::8")
    val DNS_CLOUDFLARE_DNS_ADDRESSES = arrayListOf("104.16.248.249", "104.16.249.249", "2606:4700::6810:f8f9", "2606:4700::6810:f9f9")
    val DNS_CLOUDFLARE_WARP_ADDRESSES = arrayListOf("162.159.192.1", "2606:4700:d0::a29f:c001")
    val DNS_DNSPOD_DOH_ADDRESSES = arrayListOf("1.12.12.12", "120.53.53.53")
    val DNS_DNSPOD_DOT_ADDRESSES = arrayListOf("1.12.12.12", "120.53.53.53")
    val DNS_GOOGLE_ADDRESSES = arrayListOf("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844")
    val DNS_QUAD9_ADDRESSES = arrayListOf("9.9.9.9", "149.112.112.112", "2620:fe::fe", "2620:fe::9")
    val DNS_SB_ADDRESSES = arrayListOf("45.11.45.11", "185.222.222.222", "2a09::", "2a11::")
    val DNS_YANDEX_ADDRESSES = arrayListOf("77.88.8.8", "77.88.8.1", "2a02:6b8::feed:0ff", "2a02:6b8:0:1::feed:0ff")

    //minimum list https://serverfault.com/a/304791
    val ROUTED_IP_LIST = arrayListOf(
        "0.0.0.0/5",
        "8.0.0.0/7",
        "11.0.0.0/8",
        "12.0.0.0/6",
        "16.0.0.0/4",
        "32.0.0.0/3",
        "64.0.0.0/2",
        "128.0.0.0/3",
        "160.0.0.0/5",
        "168.0.0.0/6",
        "172.0.0.0/12",
        "172.32.0.0/11",
        "172.64.0.0/10",
        "172.128.0.0/9",
        "173.0.0.0/8",
        "174.0.0.0/7",
        "176.0.0.0/4",
        "192.0.0.0/9",
        "192.128.0.0/11",
        "192.160.0.0/13",
        "192.169.0.0/16",
        "192.170.0.0/15",
        "192.172.0.0/14",
        "192.176.0.0/12",
        "192.192.0.0/10",
        "193.0.0.0/8",
        "194.0.0.0/7",
        "196.0.0.0/6",
        "200.0.0.0/5",
        "208.0.0.0/4",
        "240.0.0.0/4"
    )

    val PRIVATE_IP_LIST = arrayListOf(
        "0.0.0.0/8",
        "10.0.0.0/8",
        "127.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "224.0.0.0/4"
    )

    const val IRAN_GEO_FILES_SOURCE = "FDeghy/Iran-v2ray-rules"

    val GEO_FILES_SOURCES = arrayListOf(
        IRAN_GEO_FILES_SOURCE,
        "Loyalsoldier/v2ray-rules-dat",
        "runetfreedom/russia-v2ray-rules-dat"
    )

    /**
     * The names the sources had before their repos were renamed. A saved selection
     * is carried over, or the Asset screen would keep downloading from a repo that
     * is no longer there and never fetch a new geo file.
     */
    val LEGACY_GEO_FILES_SOURCES = mapOf(
        "Loyalsoldier/xray-rules-dat" to "Loyalsoldier/v2ray-rules-dat",
        "runetfreedom/russia-xray-rules-dat" to "runetfreedom/russia-v2ray-rules-dat"
    )

    /**
     * Resolves a saved source to one this build can still download from. A source
     * that has been retired, including the old Iran rules repo, falls back to the
     * current default instead of leaving the Asset screen on a dead URL.
     */
    fun resolveGeoFilesSource(saved: String?): String =
        GEO_FILES_SOURCES.firstOrNull { it == saved }
            ?: saved?.let { LEGACY_GEO_FILES_SOURCES[it] }
            ?: GEO_FILES_SOURCES.first()

    val BUILTIN_OUTBOUND_TAGS = setOf(
        TAG_PROXY,
        TAG_DIRECT,
        TAG_BLOCKED,
    )

    val OBSERVATORY_DURATION_PATTERN = Regex("""[1-9]\d*(ms|s|m|h)""")
}
