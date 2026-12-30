package com.aras.client.core

import android.content.Context
import android.text.TextUtils
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.aras.client.AppConfig
import com.aras.client.core.aether.AetherCoreManager
import com.aras.client.core.aether.AetherExitNodeResolver
import com.aras.client.dto.ConfigResult
import com.aras.client.dto.CoreConfigContext
import com.aras.client.dto.XrayConfig
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.RulesetItem
import com.aras.client.enums.BalancerStrategyType
import com.aras.client.enums.CoreResolvedType
import com.aras.client.enums.EConfigType
import com.aras.client.fmt.CustomFmt
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.SettingsManager
import com.aras.client.R
import com.aras.client.util.DnsBootstrap
import com.aras.client.util.JsonUtil
import com.aras.client.util.LogUtil
import com.aras.client.util.PackageUidResolver
import com.aras.client.util.Utils

object CoreConfigManager {
    private var initConfigCache: String? = null
    private var initConfigCacheWithTun: String? = null

    //region get config function

    /**
     * Build the runtime configuration for normal startup.
     */
    fun getXrayConfig(context: Context, guid: String): ConfigResult {
        try {
            val configContext = CoreConfigContextBuilder.build(context, guid)
                ?: return ConfigResult(
                    status = false,
                    guid = guid,
                    errorMessage = "Failed to build config context"
                )
            if (configContext.isCustom) {
                return buildXrayCustomConfig(configContext)
            }
            return toConfigResult(configContext, buildUnifiedConfig(configContext))
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to get Xray config", e)
            return ConfigResult(
                status = false,
                guid = guid,
                errorMessage = "Failed to get Xray config: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    /**
     * Build a lightweight configuration for latency testing.
     *
     * The core flow is reused, then non-essential sections are removed.
     */
    fun getXrayConfig4Speedtest(context: Context, guid: String): ConfigResult {
        try {
            val configContext = CoreConfigContextBuilder.build(context, guid)
                ?: return ConfigResult(
                    status = false,
                    guid = guid,
                    errorMessage = "Failed to build config context"
                )
            if (configContext.isCustom) {
                val custom = buildXrayCustomConfig(configContext)
                if (!custom.status) return custom
                val testable = CustomFmt.rewriteForOutboundTest(custom.content)
                    ?: return custom
                return custom.copy(content = testable)
            }
            val xrayConfig = buildUnifiedConfig(configContext)
            postProcessForSpeedtest(xrayConfig)

            return toConfigResult(configContext, xrayConfig)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to get Xray config for speedtest", e)
            return ConfigResult(
                status = false,
                guid = guid,
                errorMessage = "Failed to get Xray config: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    /**
     * Build configuration for custom profiles.
     */
    private fun buildXrayCustomConfig(configContext: CoreConfigContext): ConfigResult {
        val context = configContext.context
        val raw = MmkvManager.decodeServerRaw(configContext.guid)
            ?: return ConfigResult(
                status = false,
                guid = configContext.guid,
                errorMessage = "Failed to build config context, config is empty"
            )
        val result = ConfigResult(true, configContext.guid, raw)

        val json = JsonUtil.parseString(raw)?.takeIf { it.isJsonObject }?.asJsonObject ?: return result

        // Inject or remove traffic statistics configuration based on user preference
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_SPEED_ENABLED) == true) {
            if (!json.has("stats")) {
                json.add("stats", JsonObject())
            }
            if (!json.has("policy")) {
                val policyObj = JsonObject()
                val systemObj = JsonObject()
                systemObj.addProperty("statsOutboundUplink", true)
                systemObj.addProperty("statsOutboundDownlink", true)
                policyObj.add("system", systemObj)
                json.add("policy", policyObj)
            }
        } else {
            json.remove("stats")
            json.remove("policy")
        }

        if (!needTun()) {
            return JsonUtil.toJsonPretty(json)?.let { ConfigResult(true, configContext.guid, it) } ?: result
        }

        // Check whether package names need to be replaced with UIDs
        if (SettingsManager.canUseProcessRouting()) {
            val rulesJson = json.get("routing")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("rules")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: JsonArray()

            for (elem in rulesJson) {
                val rule = elem.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val process = rule.get("process")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                val packages = process.mapNotNull {
                    it.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                }.takeIf { it.isNotEmpty() } ?: continue
                val uids = PackageUidResolver.packageNamesToUids(context, packages).takeIf { it.isNotEmpty() } ?: continue

                rule.add("process", JsonArray().apply { uids.forEach { add(it) } })
            }
        }

        // check if tun inbound exists
        val inboundsJson = json.get("inbounds")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: JsonArray().also { json.add("inbounds", it) }
        val tunNotExists = inboundsJson.none { elem ->
            elem.isJsonObject && elem.asJsonObject.get("protocol")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString == "tun"
        }

        if (tunNotExists) {
            // add tun inbound from template
            val templateConfig = initXrayConfig(configContext)
            templateConfig.inbounds.firstOrNull { it.tag == "tun" }?.let { inboundTun ->
                inboundTun.settings?.mtu = SettingsManager.getVpnMtu()
                inboundsJson.add(JsonUtil.parseString(JsonUtil.toJson(inboundTun)))
            }
        }

        return JsonUtil.toJsonPretty(json)?.let { ConfigResult(true, configContext.guid, it) } ?: result
    }

    /**
     * Build one unified configuration for every non-custom profile type.
     *
     * The analyzed outbound plan is consumed in order and converted to concrete
     * outbounds before routing, DNS, and runtime extras are assembled.
     */
    private fun buildUnifiedConfig(configContext: CoreConfigContext): XrayConfig {
        require(configContext.resolvedOutbounds.isNotEmpty()) { "resolvedOutbounds must not be empty for a non-CUSTOM context" }
        val primaryResolvedOutbound = configContext.resolvedOutbounds.first()

        val xrayConfig = initXrayConfig(configContext)
        xrayConfig.log.loglevel = MmkvManager.decodeSettingsString(AppConfig.PREF_LOGLEVEL) ?: "warning"
        xrayConfig.remarks = primaryResolvedOutbound.profile.remarks

        configureInbounds(xrayConfig)

        if (xrayConfig.outbounds.isNotEmpty()) {
            xrayConfig.outbounds.removeAt(0)
        }
        val existingTags = xrayConfig.outbounds.mapTo(mutableSetOf()) { it.tag }
        val policyGroupBalancerTags = mutableMapOf<String, String>()
        val balancerStrategies = mutableListOf<BalancerStrategy>()

        // resolvedOutbounds is a single ordered plan: index 0 is primary and must be prepended,
        // the rest are routing outbounds and can be appended.
        configContext.resolvedOutbounds.forEachIndexed { index, spec ->
            buildOutbounds(
                resolvedOutbound = spec,
                prepend = index == 0,
                existingTags = existingTags,
                xrayConfig = xrayConfig,
                policyGroupBalancerTags = policyGroupBalancerTags,
                balancerStrategies = balancerStrategies,
            )
        }

        // User routing rules (policyGroupBalancerTags rewrites TAG_PROXY→balancer when main is POLICYGROUP).
        configureRouting(configContext, xrayConfig, policyGroupBalancerTags)
        configureFakeDns(xrayConfig)
        configureDns(configContext, xrayConfig, policyGroupBalancerTags)
        configureLocalDns(configContext, xrayConfig)
        configureRootModeDns(xrayConfig)

        // (added by getDns / getCustomLocalDns) to use the balancer, then add
        // the catch-all balancer rule.
        if (primaryResolvedOutbound.resolvedType == CoreResolvedType.POLICYGROUP) {
            if (xrayConfig.routing.domainStrategy == "IPIfNonMatch") {
                xrayConfig.routing.rules.add(
                    XrayConfig.RoutingBean.RulesBean(
                        ip = arrayListOf("0.0.0.0/0", "::/0"),
                        balancerTag = AppConfig.TAG_BALANCER,
                    )
                )
            } else {
                xrayConfig.routing.rules.add(
                    XrayConfig.RoutingBean.RulesBean(
                        network = "tcp,udp",
                        balancerTag = AppConfig.TAG_BALANCER,
                    )
                )
            }
        }

        applyObservability(xrayConfig, balancerStrategies)
        applySpeedDisabled(xrayConfig)
        resolveOutboundDomainsToHosts(xrayConfig)

        applyAetherExitNode(primaryResolvedOutbound, xrayConfig)

        return xrayConfig
    }

    /**
     * The Aether exit node: when the profile names one, the aether core's own
     * dialer points at a dedicated SOCKS inbound of this Xray config and
     * everything the core sends out leaves through an outbound tagged
     * exit-node — either Freedom (no node named, obfuscation/mode only) or the
     * outbound of the ONE profile that has the name, built the way a proxy
     * chain builds a hop, with the tag changed alone.
     *
     * The inbound listens on aetherPort + EXIT_IN_PORT_OFFSET, the same port
     * AetherCoreManager appends as --upstream. No-op when the name resolves
     * to nothing the core could dial through, so a stale name degrades to the
     * direct exit instead of failing the session — the card's tooltip and
     * the editor validation tell the user when a name no longer matches.
     */
    private fun applyAetherExitNode(
        primaryResolved: CoreConfigContext.ResolvedOutbound,
        xrayConfig: XrayConfig,
    ) {
        val profile = primaryResolved.profile
        if (profile.configType != EConfigType.AETHER) return
        val name = profile.aetherExitNode?.trim().orEmpty()
        val resolved = AetherExitNodeResolver.resolve(name)
        val exitOutbound = when {
            name.isEmpty() -> XrayConfig.OutboundBean(
                tag = AppConfig.TAG_EXIT_NODE,
                protocol = "freedom",
                settings = XrayConfig.OutboundBean.OutSettingsBean(),
                mux = null,
            ).also { CoreOutboundBuilder.applyDialMode(it, profile.dialMode) }

            resolved.ok -> resolved.single?.let { node ->
                CoreOutboundBuilder.convert(node)?.apply {
                    tag = AppConfig.TAG_EXIT_NODE
                }
            }

            else -> null
        } ?: return

        val listenPort = AetherCoreManager.listenPort(profile)
        xrayConfig.inbounds.add(
            XrayConfig.InboundBean(
                tag = AppConfig.TAG_EXIT_NODE_INBOUND,
                port = listenPort + AppConfig.AETHER_EXIT_IN_PORT_OFFSET,
                protocol = "socks",
                listen = AppConfig.LOOPBACK,
                settings = XrayConfig.InboundBean.InSettingsBean(
                    auth = "noauth",
                    udp = true,
                ),
            )
        )
        xrayConfig.outbounds.add(exitOutbound)
        xrayConfig.routing.rules.add(
            0,
            XrayConfig.RoutingBean.RulesBean(
                inboundTag = arrayListOf(AppConfig.TAG_EXIT_NODE_INBOUND),
                outboundTag = AppConfig.TAG_EXIT_NODE,
            )
        )
    }

    /**
     * Convert one analyzed outbound entry into concrete outbounds and register
     * them to the runtime configuration.
     */
    private fun buildOutbounds(
        resolvedOutbound: CoreConfigContext.ResolvedOutbound,
        prepend: Boolean,
        existingTags: MutableSet<String>,
        xrayConfig: XrayConfig,
        policyGroupBalancerTags: MutableMap<String, String>,
        balancerStrategies: MutableList<BalancerStrategy>,
    ) {
        if (resolvedOutbound.tag in existingTags) {
            LogUtil.w(AppConfig.TAG, "Resolved outbound tag '${resolvedOutbound.tag}' already exists, skipping duplicated entry")
            return
        }

        when (resolvedOutbound.resolvedType) {
            CoreResolvedType.NORMAL -> handleNormalResolvedOutbound(
                resolvedOutbound = resolvedOutbound,
                prepend = prepend,
                existingTags = existingTags,
                xrayConfig = xrayConfig,
            )

            CoreResolvedType.PROXYCHAIN -> handleProxyChainResolvedOutbound(
                resolvedOutbound = resolvedOutbound,
                prepend = prepend,
                existingTags = existingTags,
                xrayConfig = xrayConfig,
            )

            CoreResolvedType.POLICYGROUP -> handlePolicyGroupResolvedOutbound(
                resolvedOutbound = resolvedOutbound,
                prepend = prepend,
                existingTags = existingTags,
                xrayConfig = xrayConfig,
                policyGroupBalancerTags = policyGroupBalancerTags,
                balancerStrategies = balancerStrategies,
            )
        }
    }

    /**
     * Build and insert a single-node outbound entry.
     */
    private fun handleNormalResolvedOutbound(
        resolvedOutbound: CoreConfigContext.ResolvedOutbound,
        prepend: Boolean,
        existingTags: MutableSet<String>,
        xrayConfig: XrayConfig,
    ) {
        val profile = resolvedOutbound.resolvedProfiles.firstOrNull() ?: run {
            LogUtil.w(AppConfig.TAG, "NORMAL resolved outbound '${resolvedOutbound.tag}' has empty resolvedProfiles, skipping")
            return
        }
        val outbound = convertProfile2Outbound(profile) ?: run {
            LogUtil.w(AppConfig.TAG, "Could not convert NORMAL resolved outbound '${resolvedOutbound.tag}' profile to outbound, skipping")
            return
        }
        outbound.tag = resolvedOutbound.tag
        if (prepend) {
            xrayConfig.outbounds.add(0, outbound)
        } else {
            xrayConfig.outbounds.add(outbound)
        }
        existingTags.add(resolvedOutbound.tag)
    }

    /**
     * Build and insert a multi-hop chain entry.
     */
    private fun handleProxyChainResolvedOutbound(
        resolvedOutbound: CoreConfigContext.ResolvedOutbound,
        prepend: Boolean,
        existingTags: MutableSet<String>,
        xrayConfig: XrayConfig,
    ) {
        // Pair each outbound with the profile it came from: an Aether profile lowers to a
        // socks outbound, so the outbound alone cannot say which hop it was.
        val hopPairs = resolvedOutbound.resolvedProfiles
            .mapNotNull { profile -> convertProfile2Outbound(profile)?.let { it to profile } }
        val chainOutbounds = hopPairs.map { it.first }.toMutableList()
        if (chainOutbounds.isEmpty()) {
            LogUtil.w(AppConfig.TAG, "PROXYCHAIN resolved outbound '${resolvedOutbound.tag}' has no valid profiles, skipping")
            return
        }
        if (chainOutbounds.size == 1) {
            val outbound = chainOutbounds.first()
            outbound.tag = resolvedOutbound.tag
            if (prepend) {
                xrayConfig.outbounds.add(0, outbound)
            } else {
                xrayConfig.outbounds.add(outbound)
            }
            existingTags.add(resolvedOutbound.tag)
            return
        }

        val chainTags = chainOutbounds.mapIndexed { index, _ ->
            if (index == 0) {
                resolvedOutbound.tag
            } else {
                "${AppConfig.TAG_PROXY}-${resolvedOutbound.tag}-$index"
            }
        }
        if (chainTags.any { it in existingTags }) {
            LogUtil.w(
                AppConfig.TAG,
                "PROXYCHAIN resolved outbound '${resolvedOutbound.tag}' has colliding hop tags, skipping"
            )
            return
        }

        // An Aether hop reaches only the aether core on loopback, so it can carry the
        // hops before it but must itself be the one that dials the internet: nothing
        // can be dialed through it, and it cannot be dialed through anything. That is
        // the last hop of the chain. A Psiphon or Tor hop is the same kind of hop.
        val aetherAt = hopPairs.indexOfLast { it.second.configType.isCarrierOnly || it.second.configType == EConfigType.AETHER }
        if (aetherAt >= 0 && aetherAt != chainOutbounds.lastIndex) {
            LogUtil.w(
                AppConfig.TAG,
                "PROXYCHAIN resolved outbound '${resolvedOutbound.tag}' has an Aether hop that is not " +
                    "the exit hop, skipping: the core it dials is on loopback and cannot be chained through"
            )
            return
        }

        chainOutbounds.forEachIndexed { index, outbound ->
            outbound.tag = chainTags[index]
        }
        for (i in 0 until chainOutbounds.size - 1) {
            chainOutbounds[i].ensureSockopt().dialerProxy = chainOutbounds[i + 1].tag
        }

        if (prepend) {
            xrayConfig.outbounds.addAll(0, chainOutbounds)
        } else {
            xrayConfig.outbounds.addAll(chainOutbounds)
        }
        chainOutbounds.forEach { existingTags.add(it.tag) }
    }

    /**
     * Build and insert a policy-group entry and its balancer metadata.
     */
    private fun handlePolicyGroupResolvedOutbound(
        resolvedOutbound: CoreConfigContext.ResolvedOutbound,
        prepend: Boolean,
        existingTags: MutableSet<String>,
        xrayConfig: XrayConfig,
        policyGroupBalancerTags: MutableMap<String, String>,
        balancerStrategies: MutableList<BalancerStrategy>,
    ) {
        val memberPairs = resolvedOutbound.resolvedProfiles.mapNotNull { profile ->
            convertProfile2Outbound(profile)?.let { ob -> ob to profile }
        }
        if (memberPairs.isEmpty()) {
            LogUtil.w(AppConfig.TAG, "POLICYGROUP resolved outbound '${resolvedOutbound.tag}' has no valid member outbounds, skipping")
            return
        }

        val memberTagPrefix = "${AppConfig.TAG_PROXY}-${resolvedOutbound.tag}-"
        val membersToAdd = mutableListOf<XrayConfig.OutboundBean>()
        memberPairs.forEachIndexed { index, (outbound, profile) ->
            val memberTag = "$memberTagPrefix${index + 1}-${profile.remarks.trim()}"
            if (memberTag in existingTags) {
                return@forEachIndexed
            }
            outbound.tag = memberTag
            membersToAdd.add(outbound)
            existingTags.add(memberTag)
        }

        if (membersToAdd.isEmpty()) {
            LogUtil.w(
                AppConfig.TAG,
                "POLICYGROUP resolved outbound '${resolvedOutbound.tag}' produced no unique member tags, skipping"
            )
            return
        }

        if (prepend) {
            xrayConfig.outbounds.addAll(0, membersToAdd)
        } else {
            xrayConfig.outbounds.addAll(membersToAdd)
        }

        val balancerTag = if (resolvedOutbound.tag == AppConfig.TAG_PROXY) {
            AppConfig.TAG_BALANCER
        } else {
            "${AppConfig.TAG_BALANCER_PRE}-${resolvedOutbound.tag}"
        }
        val strategyType = BalancerStrategyType.from(resolvedOutbound.profile.policyGroupType)
        val fallbackTag = if (strategyType.supportsObservatory && resolvedOutbound.profile.policyGroupTestOutbounds != false) {
            resolvedOutbound.profile.policyGroupFallbackTag
                ?.takeIf { it.isNotEmpty() && it != AppConfig.TAG_PROXY }
            // Xray excludes dead random/roundRobin candidates only when fallbackTag is set;
            // without this default, an enabled empty field creates no observatory.
                ?: membersToAdd.first().tag
        } else null
        val strategy = buildBalancerStrategy(
            strategyType = strategyType,
            selector = listOf(memberTagPrefix),
            balancerTag = balancerTag,
            fallbackTag = fallbackTag,
        )
        val existingBalancers = xrayConfig.routing.balancers?.toMutableList() ?: mutableListOf()
        if (existingBalancers.none { it.tag == balancerTag }) {
            existingBalancers.add(strategy.balancer)
            xrayConfig.routing.balancers = existingBalancers
        }
        balancerStrategies.add(strategy)
        policyGroupBalancerTags[resolvedOutbound.tag] = balancerTag
    }

    /**
     * Trim runtime sections that are not needed for latency testing.
     */
    private fun postProcessForSpeedtest(xrayConfig: XrayConfig) {
        xrayConfig.log.loglevel = MmkvManager.decodeSettingsString(AppConfig.PREF_LOGLEVEL) ?: "warning"
        xrayConfig.inbounds.clear()
        xrayConfig.routing.rules.clear()
        xrayConfig.dns = null
        xrayConfig.fakedns = null
        xrayConfig.stats = null
        xrayConfig.policy = null
        xrayConfig.outbounds.forEach { key -> key.mux = null }
    }

    /**
     * Serialize a runtime configuration into a standard result object.
     */
    private fun toConfigResult(configContext: CoreConfigContext, xrayConfig: XrayConfig): ConfigResult {
        val context = configContext.context
        // The ECH config queries of the TLS outbounds go through their ECH outbounds, which
        // EchOutbound.serialize checks, links and appends after every other outbound
        val serialized = EchOutbound.serialize(xrayConfig)
        if (serialized !is EchOutbound.Result.Done) {
            val message = when (serialized) {
                is EchOutbound.Result.Invalid -> when (serialized.error) {
                    EchOutbound.Error.INVALID_JSON ->
                        context.getString(
                            R.string.toast_malformed_json_detail,
                            context.getString(R.string.server_lab_ech_outbound)
                        )
                    EchOutbound.Error.NEEDS_ECH_CONFIG_LIST -> context.getString(R.string.toast_ech_outbound_needs_ech_config_list)
                    EchOutbound.Error.INVALID_TAG -> context.getString(R.string.toast_ech_outbound_invalid_tag)
                }
                is EchOutbound.Result.TagConflict -> context.getString(
                    R.string.toast_ech_outbound_tag_conflict, serialized.tag
                )
            }
            LogUtil.e(AppConfig.TAG, message)
            return ConfigResult(false, configContext.guid, "", message)
        }
        return ConfigResult(
            status = true,
            guid = configContext.guid,
            content = serialized.content
        )
    }

    /**
     * Load the base template from cache or assets and parse it.
     */
    private fun initXrayConfig(configContext: CoreConfigContext): XrayConfig {
        val context = configContext.context
        val assets: String
        if (needTun()) {
            assets = initConfigCacheWithTun ?: Utils.readTextFromAssets(context, "xray_config_with_tun.json")
            if (TextUtils.isEmpty(assets)) {
                error("Missing asset: xray_config_with_tun.json")
            }
            initConfigCacheWithTun = assets
        } else {
            assets = initConfigCache ?: Utils.readTextFromAssets(context, "xray_config.json")
            if (TextUtils.isEmpty(assets)) {
                error("Missing asset: xray_config.json")
            }
            initConfigCache = assets
        }
        return JsonUtil.fromJson(assets, XrayConfig::class.java)
            ?: error("Failed to parse config template")
    }


    //endregion


    //region some sub function

    private fun needTun(): Boolean {
        return SettingsManager.isVpnMode() && !SettingsManager.isUsingHevTun()
    }

    /**
     * Configure inbound listeners and related runtime options.
     */
    private fun configureInbounds(xrayConfig: XrayConfig) {
        val vpn = SettingsManager.isVpnMode()
        val useHev = SettingsManager.isUsingHevTun()
        val forcedByHev = vpn && useHev
        val forcedBySocksRoot = SettingsManager.isRootMode()
                || MmkvManager.decodeSettingsBool(AppConfig.PREF_ROOT_LAN_SHARING)

        val enableLocalProxy = forcedByHev || forcedBySocksRoot || MmkvManager.decodeSettingsBool(AppConfig.PREF_ENABLE_LOCAL_PROXY, true)

        val socksPort = SettingsManager.getSocksPort()
        val socksUsername = SettingsManager.getSocksUsername()
        val socksPassword = SettingsManager.getSocksPassword()
        val inbound1 = xrayConfig.inbounds[0]
        if (inbound1.settings == null) {
            inbound1.settings = XrayConfig.InboundBean.InSettingsBean()
        }

        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_PROXY_SHARING) != true) {
            inbound1.listen = AppConfig.LOOPBACK
        }
        inbound1.port = socksPort
        inbound1.settings?.udp = MmkvManager.decodeSettingsBool(AppConfig.PREF_SOCKS_ENABLE_UDP, true)
        if (socksUsername != null && socksPassword != null) {
            inbound1.settings?.auth = "password"
            inbound1.settings?.accounts = listOf(
                XrayConfig.InboundBean.InSettingsBean.SocksAccountBean(
                    user = socksUsername,
                    pass = socksPassword
                )
            )
        } else {
            inbound1.settings?.auth = "noauth"
            inbound1.settings?.accounts = null
        }
        val fakedns = MmkvManager.decodeSettingsBool(AppConfig.PREF_FAKE_DNS_ENABLED) == true
        val sniffAllTlsAndHttp =
            MmkvManager.decodeSettingsBool(AppConfig.PREF_SNIFFING_ENABLED, true) != false
        inbound1.sniffing?.enabled = fakedns || sniffAllTlsAndHttp
        inbound1.sniffing?.routeOnly =
            MmkvManager.decodeSettingsBool(AppConfig.PREF_ROUTE_ONLY_ENABLED, false)
        if (!sniffAllTlsAndHttp) {
            inbound1.sniffing?.destOverride?.clear()
        }
        if (fakedns) {
            inbound1.sniffing?.destOverride?.add("fakedns")
        }

        if (!Utils.isXray()) {
            val inbound2 = JsonUtil.fromJson(JsonUtil.toJson(inbound1), XrayConfig.InboundBean::class.java)
                ?: error("Failed to clone inbound template")
            inbound2.tag = EConfigType.HTTP.name.lowercase()
            inbound2.port = SettingsManager.getHttpPort()
            inbound2.protocol = EConfigType.HTTP.name.lowercase()
            inbound2.settings?.auth = null
            inbound2.settings?.udp = null
            xrayConfig.inbounds.add(inbound2)
        }

        if (!enableLocalProxy) {
            xrayConfig.inbounds.removeIf { it.protocol == "socks" || it.protocol == "http" }
        }

        if (needTun()) {
            val inboundTun = xrayConfig.inbounds.firstOrNull { e -> e.tag == "tun" }
            inboundTun?.settings?.mtu = SettingsManager.getVpnMtu()
            inboundTun?.sniffing = inbound1.sniffing
        }
    }

    /**
     * Enable fake DNS when local DNS and fake DNS are both enabled.
     */
    private fun configureFakeDns(xrayConfig: XrayConfig) {
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_LOCAL_DNS_ENABLED) == true
            && MmkvManager.decodeSettingsBool(AppConfig.PREF_FAKE_DNS_ENABLED) == true
        ) {
            xrayConfig.fakedns = listOf(XrayConfig.FakednsBean())
        }
    }

    /**
     * Collect domain rules that target one outbound tag.
     */
    private fun collectUserRuleDomainsByTag(tag: String): ArrayList<String> {
        val domain = ArrayList<String>()

        val rulesetItems = MmkvManager.decodeRoutingRulesets()
        rulesetItems?.forEach { key ->
            if (key.appliesToAllApps && key.outboundTag == tag && !key.domain.isNullOrEmpty()) {
                key.domain?.forEach {
                    domain.add(it)
                }
            }
        }

        return domain
    }

    /**
     * Collect domain rules that target non-builtin outbound tags.
     */
    private fun collectCustomOutboundDomains(): ArrayList<String> {
        val domain = ArrayList<String>()

        val rulesetItems = MmkvManager.decodeRoutingRulesets()
        rulesetItems?.forEach { key ->
            if (key.appliesToAllApps && !AppConfig.BUILTIN_OUTBOUND_TAGS.contains(key.outboundTag)
                && !key.domain.isNullOrEmpty()
            ) {
                key.domain?.forEach {
                    domain.add(it)
                }
            }
        }

        return domain
    }

    /**
     * Configure local DNS inbounds, outbounds, and routing rules.
     */
    private fun configureLocalDns(configContext: CoreConfigContext, xrayConfig: XrayConfig) {
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_LOCAL_DNS_ENABLED) != true) {
            return
        }

        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_FAKE_DNS_ENABLED) == true) {
            val geositeCn = arrayListOf(AppConfig.GEOSITE_CN)
            val routingDomains = configContext.routingDomainRules
                .asSequence()
                .filter { it.outboundTag != AppConfig.TAG_BLOCKED }
                .flatMap { it.domain.asSequence() }
                .toList()
                .distinct()
            val finalDomain = geositeCn + routingDomains
            // fakedns with all domains to make it always top priority
            xrayConfig.dns?.servers?.add(
                0,
                XrayConfig.DnsBean.ServersBean(
                    address = "fakedns",
                    domains = finalDomain
                )
            )
        }

        if (SettingsManager.isVpnMode()) {
            if (SettingsManager.isUsingHevTun()) {
                //hev-socks5-tunnel dns routing
                xrayConfig.routing.rules.add(
                    0, XrayConfig.RoutingBean.RulesBean(
                        inboundTag = arrayListOf("socks"),
                        outboundTag = "dns-out",
                        port = "53",
                    )
                )
            } else {
                xrayConfig.routing.rules.add(
                    0, XrayConfig.RoutingBean.RulesBean(
                        inboundTag = arrayListOf("tun"),
                        outboundTag = "dns-out",
                        port = "53",
                    )
                )
            }
        }

        // DNS outbound
        if (xrayConfig.outbounds.none { e -> e.protocol == "dns" && e.tag == "dns-out" }) {
            xrayConfig.outbounds.add(
                XrayConfig.OutboundBean(
                    protocol = "dns",
                    tag = "dns-out",
                    settings = null,
                    streamSettings = null,
                    mux = null
                )
            )
        }
    }

    /**
     * In the root mode the whole device's traffic (incl. raw DNS) is funneled
     * into the core's SOCKS inbound, exactly like the VPN+hev path. Hijack port-53 to the
     * core's DNS module so queries are resolved via the configured resolver through the
     * proxy instead of leaking to (or being mis-resolved by) the local network resolver.
     * Independent of the local-DNS toggle, which is not exposed for root mode.
     */
    private fun configureRootModeDns(xrayConfig: XrayConfig) {
        if (!SettingsManager.isRootMode()) return

        if (xrayConfig.routing.rules.none { it.outboundTag == "dns-out" && it.port == "53" }) {
            xrayConfig.routing.rules.add(
                0,
                XrayConfig.RoutingBean.RulesBean(
                    inboundTag = arrayListOf("socks"),
                    outboundTag = "dns-out",
                    port = "53",
                )
            )
        }
        if (xrayConfig.outbounds.none { it.protocol == "dns" && it.tag == "dns-out" }) {
            xrayConfig.outbounds.add(
                XrayConfig.OutboundBean(
                    protocol = "dns",
                    tag = "dns-out",
                    settings = null,
                    streamSettings = null,
                    mux = null
                )
            )
        }
    }

    /**
     * Remove speed-test runtime sections when the feature is disabled.
     */
    private fun applySpeedDisabled(xrayConfig: XrayConfig) {
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_SPEED_ENABLED) != true) {
            xrayConfig.stats = null
            xrayConfig.policy = null
        }
    }

    /*
    /**
     * Configure DNS servers, hosts, and DNS routing rules.
     */
    private fun configureDns(
        xrayConfig: XrayConfig,
        policyGroupBalancerTags: Map<String, String>,
    ) {
        val hosts = mutableMapOf<String, Any>()
        val servers = ArrayList<Any>()

        //remote Dns
        val remoteDns = SettingsManager.getRemoteDnsServers()
        val proxyDomain = (collectUserRuleDomainsByTag(AppConfig.TAG_PROXY) + collectCustomOutboundDomains()).distinct()
        remoteDns.forEach {
            servers.add(it)
        }
        if (proxyDomain.isNotEmpty()) {
            servers.add(
                XrayConfig.DnsBean.ServersBean(
                    address = remoteDns.first(),
                    domains = proxyDomain,
                )
            )
        }

        // domestic DNS
        val domesticDns = SettingsManager.getDomesticDnsServers()
        val directDomain = collectUserRuleDomainsByTag(AppConfig.TAG_DIRECT)
        val isCnRoutingMode = directDomain.contains(AppConfig.GEOSITE_CN)
        val cnRegionFilter = { domain: String ->
            domain.startsWith("geosite:") && (domain.endsWith("-cn") || domain.endsWith("@cn"))
                    || domain == AppConfig.GEOSITE_CN
        }
        val finalDirectDomain = if (isCnRoutingMode) directDomain.filterNot {
            cnRegionFilter(it)
        } else directDomain
        val domesticDnsTags = mutableListOf<String>()
        domesticDns.forEachIndexed { index, element ->
            val tag = AppConfig.TAG_DOMESTIC_DNS + index
            servers.add(
                XrayConfig.DnsBean.ServersBean(
                    address = element,
                    domains = finalDirectDomain,
                    skipFallback = true,
                    tag = tag
                )
            )
            domesticDnsTags.add(tag)
        }
        if (isCnRoutingMode) {
            val geoipCn = arrayListOf(AppConfig.GEOIP_CN)
            val cnRegionDomain = directDomain.filter { cnRegionFilter(it) }
            domesticDns.forEachIndexed { index, element ->
                val geositeCnDnsTag = AppConfig.TAG_DOMESTIC_DNS + index + "_cn_expect"
                servers.add(
                    XrayConfig.DnsBean.ServersBean(
                        address = element,
                        domains = cnRegionDomain,
                        expectIPs = geoipCn,
                        skipFallback = true,
                        tag = geositeCnDnsTag
                    )
                )
                domesticDnsTags.add(geositeCnDnsTag)
            }
        }

        //block dns
        val blkDomain = collectUserRuleDomainsByTag(AppConfig.TAG_BLOCKED)
        if (blkDomain.isNotEmpty()) {
            hosts.putAll(blkDomain.map { it to AppConfig.LOOPBACK })
        }

        // hardcode googleapi rule to fix play store problems
        hosts[AppConfig.GOOGLEAPIS_CN_DOMAIN] = AppConfig.GOOGLEAPIS_COM_DOMAIN

        // hardcode popular Android Private DNS rule to fix localhost DNS problem
        hosts[AppConfig.DNS_ALIDNS_DOMAIN] = AppConfig.DNS_ALIDNS_ADDRESSES
        hosts[AppConfig.DNS_CISCO_SSE_DOMAIN] = AppConfig.DNS_CISCO_SSE_ADDRESSES
        hosts[AppConfig.DNS_CISCO_UMBRELLA_DOMAIN] = AppConfig.DNS_CISCO_UMBRELLA_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_ONE_DOMAIN] = AppConfig.DNS_CLOUDFLARE_ONE_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_ONEDOT_DNS_DOMAIN] = AppConfig.DNS_CLOUDFLARE_ONEDOT_DNS_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_DNS_COM_DOMAIN] = AppConfig.DNS_CLOUDFLARE_DNS_COM_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_DNS_DOMAIN] = AppConfig.DNS_CLOUDFLARE_DNS_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_WARP_DOMAIN] = AppConfig.DNS_CLOUDFLARE_WARP_ADDRESSES
        hosts[AppConfig.DNS_DNSPOD_DOH_DOMAIN] = AppConfig.DNS_DNSPOD_DOH_ADDRESSES
        hosts[AppConfig.DNS_DNSPOD_DOT_DOMAIN] = AppConfig.DNS_DNSPOD_DOT_ADDRESSES
        hosts[AppConfig.DNS_GOOGLE_DOMAIN] = AppConfig.DNS_GOOGLE_ADDRESSES
        hosts[AppConfig.DNS_QUAD9_DOMAIN] = AppConfig.DNS_QUAD9_ADDRESSES
        hosts[AppConfig.DNS_SB_DOMAIN] = AppConfig.DNS_SB_ADDRESSES
        hosts[AppConfig.DNS_YANDEX_DOMAIN] = AppConfig.DNS_YANDEX_ADDRESSES

        // User DNS hosts
        hosts.putAll(parseUserDnsHosts(MmkvManager.decodeSettingsString(AppConfig.PREF_DNS_HOSTS)))

        // DNS dns
        xrayConfig.dns = XrayConfig.DnsBean(
            servers = servers,
            hosts = hosts,
            tag = AppConfig.TAG_DNS,
            enableParallelQuery = if ((domesticDns.size + remoteDns.size) > 2) true else null
        )

        // DNS routing
        xrayConfig.routing.rules.add(
            XrayConfig.RoutingBean.RulesBean(
                outboundTag = AppConfig.TAG_DIRECT,
                inboundTag = domesticDnsTags,
                domain = null
            )
        )
        val dnsProxyBalancerTag = policyGroupBalancerTags[AppConfig.TAG_PROXY]
        if (dnsProxyBalancerTag != null) {
            xrayConfig.routing.rules.add(
                XrayConfig.RoutingBean.RulesBean(
                    balancerTag = dnsProxyBalancerTag,
                    inboundTag = arrayListOf(AppConfig.TAG_DNS),
                    domain = null
                )
            )
        } else {
            xrayConfig.routing.rules.add(
                XrayConfig.RoutingBean.RulesBean(
                    outboundTag = AppConfig.TAG_PROXY,
                    inboundTag = arrayListOf(AppConfig.TAG_DNS),
                    domain = null
                )
            )
        }
    }
    */

    /**
     * Configure DNS servers, hosts, and DNS routing rules.
     */
    private fun configureDns(
        configContext: CoreConfigContext,
        xrayConfig: XrayConfig,
        policyGroupBalancerTags: Map<String, String>,
    ) {
        val servers = ArrayList<Any>()
        val remoteDns = SettingsManager.getRemoteDnsServers()
        val domesticDns = SettingsManager.getDomesticDnsServers()

        remoteDns.forEach { servers.add(it) }

        val hosts = buildDnsHostsFromRoutingRules(configContext)
        // Off unless turned on. It only changes the DNS once the last two routing
        // rules agree on a region, which the Iran preset's never do.
        val validateRegion = MmkvManager.decodeSettingsBool(AppConfig.PREF_DNS_VALIDATE_REGION, false)
        val cnDomesticDnsTags = buildDnsCnModeFromRoutingRules(configContext, servers, domesticDns)
        val domesticDnsTags = buildDnsFromRoutingRules(
            configContext = configContext,
            servers = servers,
            remoteDns = remoteDns,
            domesticDns = domesticDns,
            excludeRegionDomains = validateRegion,
        )
        domesticDnsTags.addAll(cnDomesticDnsTags)
        domesticDnsTags.addAll(
            buildDnsValidateRegionFromRoutingRules(
                configContext = configContext,
                servers = servers,
                remoteDns = remoteDns,
                domesticDns = domesticDns,
                validateRegion = validateRegion,
            )
        )

        xrayConfig.dns = XrayConfig.DnsBean(
            servers = servers,
            hosts = hosts,
            tag = AppConfig.TAG_DNS,
            enableParallelQuery = MmkvManager.decodeSettingsBool(AppConfig.PREF_DNS_PARALLEL_QUERY, false),
            serveStale = MmkvManager.decodeSettingsBool(AppConfig.PREF_DNS_SERVE_STALE, false),
        )

        if (domesticDnsTags.isNotEmpty()) {
            xrayConfig.routing.rules.add(
                XrayConfig.RoutingBean.RulesBean(
                    outboundTag = AppConfig.TAG_DIRECT,
                    inboundTag = ArrayList(domesticDnsTags),
                    domain = null
                )
            )
        }

        val dnsProxyBalancerTag = policyGroupBalancerTags[AppConfig.TAG_PROXY]
        if (dnsProxyBalancerTag != null) {
            xrayConfig.routing.rules.add(
                XrayConfig.RoutingBean.RulesBean(
                    balancerTag = dnsProxyBalancerTag,
                    inboundTag = arrayListOf(AppConfig.TAG_DNS),
                    domain = null
                )
            )
        } else {
            xrayConfig.routing.rules.add(
                XrayConfig.RoutingBean.RulesBean(
                    outboundTag = AppConfig.TAG_PROXY,
                    inboundTag = arrayListOf(AppConfig.TAG_DNS),
                    domain = null
                )
            )
        }
    }

    /**
     * Parses the user's "domain:address,domain:address" DNS hosts setting.
     *
     * Only the first colon separates the domain from the address, so IPv6 values
     * survive intact; surrounding whitespace is ignored and incomplete entries are
     * dropped instead of producing empty keys or addresses.
     */
    internal fun parseUserDnsHosts(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val hosts = LinkedHashMap<String, String>()
        raw.split(",").forEach { entry ->
            val trimmed = entry.trim()
            val separator = trimmed.indexOf(':')
            if (separator <= 0) return@forEach
            val domain = trimmed.substring(0, separator).trim()
            val address = trimmed.substring(separator + 1).trim()
            if (domain.isNotEmpty() && address.isNotEmpty()) {
                hosts[domain] = address
            }
        }
        return hosts
    }

    private fun buildDnsHostsFromRoutingRules(configContext: CoreConfigContext): MutableMap<String, Any> {
        val hosts = mutableMapOf<String, Any>()

        val blockDomains = configContext.routingDomainRules
            .asSequence()
            .filter { it.outboundTag == AppConfig.TAG_BLOCKED }
            .flatMap { it.domain.asSequence() }
            .toList()
        if (blockDomains.isNotEmpty()) {
            hosts.putAll(blockDomains.map { it to AppConfig.LOOPBACK })
        }

        hosts[AppConfig.GOOGLEAPIS_CN_DOMAIN] = AppConfig.GOOGLEAPIS_COM_DOMAIN
        hosts[AppConfig.DNS_ALIDNS_DOMAIN] = AppConfig.DNS_ALIDNS_ADDRESSES
        hosts[AppConfig.DNS_CISCO_SSE_DOMAIN] = AppConfig.DNS_CISCO_SSE_ADDRESSES
        hosts[AppConfig.DNS_CISCO_UMBRELLA_DOMAIN] = AppConfig.DNS_CISCO_UMBRELLA_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_ONE_DOMAIN] = AppConfig.DNS_CLOUDFLARE_ONE_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_ONEDOT_DNS_DOMAIN] = AppConfig.DNS_CLOUDFLARE_ONEDOT_DNS_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_DNS_COM_DOMAIN] = AppConfig.DNS_CLOUDFLARE_DNS_COM_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_DNS_DOMAIN] = AppConfig.DNS_CLOUDFLARE_DNS_ADDRESSES
        hosts[AppConfig.DNS_CLOUDFLARE_WARP_DOMAIN] = AppConfig.DNS_CLOUDFLARE_WARP_ADDRESSES
        hosts[AppConfig.DNS_DNSPOD_DOH_DOMAIN] = AppConfig.DNS_DNSPOD_DOH_ADDRESSES
        hosts[AppConfig.DNS_DNSPOD_DOT_DOMAIN] = AppConfig.DNS_DNSPOD_DOT_ADDRESSES
        hosts[AppConfig.DNS_GOOGLE_DOMAIN] = AppConfig.DNS_GOOGLE_ADDRESSES
        hosts[AppConfig.DNS_QUAD9_DOMAIN] = AppConfig.DNS_QUAD9_ADDRESSES
        hosts[AppConfig.DNS_SB_DOMAIN] = AppConfig.DNS_SB_ADDRESSES
        hosts[AppConfig.DNS_YANDEX_DOMAIN] = AppConfig.DNS_YANDEX_ADDRESSES

        hosts.putAll(parseUserDnsHosts(MmkvManager.decodeSettingsString(AppConfig.PREF_DNS_HOSTS)))

        return hosts
    }

    private fun buildDnsCnModeFromRoutingRules(configContext: CoreConfigContext, servers: ArrayList<Any>, domesticDns: List<String>): List<String> {
        val cnRegionFilter = { domain: String ->
            domain.startsWith("geosite:") && (domain.endsWith("-cn") || domain.endsWith("@cn"))
                    || domain == AppConfig.GEOSITE_CN
        }
        val isCnRoutingMode = configContext.routingDomainRules
            .asSequence()
            .filter { it.outboundTag == AppConfig.TAG_DIRECT }
            .flatMap { it.domain.asSequence() }
            .any { it == AppConfig.GEOSITE_CN }

        if (!isCnRoutingMode) {
            return emptyList()
        }

        val geoipCn = arrayListOf(AppConfig.GEOIP_CN)
        val cnDomains = configContext.routingDomainRules
            .asSequence()
            .filter { it.outboundTag == AppConfig.TAG_DIRECT }
            .flatMap { it.domain.asSequence() }
            .filter { cnRegionFilter(it) }
            .toList()
        if (cnDomains.isEmpty()) {
            return emptyList()
        }

        val cnDomesticDnsTags = mutableListOf<String>()
        domesticDns.forEachIndexed { index, address ->
            val cnDomesticDnsTag = "${AppConfig.TAG_DOMESTIC_DNS}_cn_expect_${index}"
            servers.add(
                XrayConfig.DnsBean.ServersBean(
                    address = address,
                    domains = cnDomains,
                    expectIPs = geoipCn,
                    skipFallback = true,
                    tag = cnDomesticDnsTag
                )
            )
            cnDomesticDnsTags.add(cnDomesticDnsTag)
        }
        return cnDomesticDnsTags
    }

    private fun buildDnsFromRoutingRules(
        configContext: CoreConfigContext,
        servers: ArrayList<Any>,
        remoteDns: List<String>,
        domesticDns: List<String>,
        excludeRegionDomains: Boolean,
    ): MutableList<String> {
        val domesticDnsTags = mutableListOf<String>()
        val regionFilter = if (excludeRegionDomains) buildRegionFilter(configContext) else { _: String -> false }
        configContext.routingDomainRules.forEachIndexed { ruleIndex, rule ->
            when (rule.outboundTag) {
                AppConfig.TAG_DIRECT -> {
                    val domains = rule.domain.filterNot { regionFilter(it) }
                    if (domains.isEmpty()) return@forEachIndexed
                    domesticDns.forEachIndexed { dnsIndex, address ->
                        val tag = "${AppConfig.TAG_DOMESTIC_DNS}_${ruleIndex}_$dnsIndex"
                        servers.add(
                            XrayConfig.DnsBean.ServersBean(
                                address = address,
                                domains = domains,
                                skipFallback = true,
                                tag = tag
                            )
                        )
                        domesticDnsTags.add(tag)
                    }
                }

                AppConfig.TAG_BLOCKED -> Unit
                else -> {
                    servers.add(
                        XrayConfig.DnsBean.ServersBean(
                            address = remoteDns.first(),
                            domains = rule.domain,
                        )
                    )
                }
            }
        }
        return domesticDnsTags
    }

    /**
     * Validate Region: resolve the region's domains through the local DNS first,
     * accepting only answers that geo-locate inside the region. A local answer
     * that does not match makes the core go on to the remote servers added right
     * after them, so a poisoned or leaked local result is replaced.
     *
     * Off when [validateRegion] is false or the routing rules name no region.
     */
    internal fun buildDnsValidateRegionFromRoutingRules(
        configContext: CoreConfigContext,
        servers: ArrayList<Any>,
        remoteDns: List<String>,
        domesticDns: List<String>,
        validateRegion: Boolean,
    ): List<String> {
        val region = configContext.routingRegion
        if (!validateRegion || region.isNullOrBlank()) {
            return emptyList()
        }

        val regionFilter = buildRegionFilter(configContext)
        val regionDomains = configContext.routingDomainRules
            .asSequence()
            .filter { it.outboundTag == AppConfig.TAG_DIRECT }
            .flatMap { it.domain.asSequence() }
            .filter { regionFilter(it) }
            .toList()
        if (regionDomains.isEmpty()) {
            return emptyList()
        }

        val geoipRegion = arrayListOf("geoip:$region")
        val tags = mutableListOf<String>()
        domesticDns.forEachIndexed { index, address ->
            val tag = "${AppConfig.TAG_DOMESTIC_DNS}_region_$index"
            servers.add(
                XrayConfig.DnsBean.ServersBean(
                    address = address,
                    domains = regionDomains,
                    expectIPs = geoipRegion,
                    skipFallback = true,
                    tag = tag,
                )
            )
            tags.add(tag)
        }
        remoteDns.forEach { address ->
            servers.add(
                XrayConfig.DnsBean.ServersBean(
                    address = address,
                    domains = regionDomains,
                    skipFallback = true,
                )
            )
        }
        return tags
    }

    private fun buildRegionFilter(configContext: CoreConfigContext): (String) -> Boolean {
        val region = configContext.routingRegion
        return if (region.isNullOrBlank()) {
            { _: String -> false }
        } else {
            { domain: String ->
                domain.startsWith("geosite:")
                        && (domain.endsWith("-$region") || domain.endsWith("@$region"))
                        || domain == "geosite:$region"
            }
        }
    }

    //endregion


    //region outbound related functions


    /**
     * Resolve outbound domains to IPs and write resolved hosts to DNS map.
     */
    private fun resolveOutboundDomainsToHosts(xrayConfig: XrayConfig) {
        if (MmkvManager.decodeSettingsString(AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD, "1") != "1") {
            return
        }

        val proxyOutboundList = xrayConfig.getAllProxyOutbound()
        val dns = xrayConfig.dns ?: return
        val newHosts = dns.hosts?.toMutableMap() ?: mutableMapOf()
        val preferIpv6 = MmkvManager.decodeSettingsBool(AppConfig.PREF_PREFER_IPV6) == true

        for (item in proxyOutboundList) {
            val domain = item.getServerAddress()
            if (domain.isNullOrEmpty() || Utils.isPureIpAddress(domain)) {
                continue
            }

            if (newHosts.containsKey(domain)) {
                item.ensureSockopt().domainStrategy = "UseIP"
                item.ensureSockopt().happyEyeballs = XrayConfig.OutboundBean.StreamSettingsBean.HappyEyeballsBean(
                    prioritizeIPv6 = preferIpv6,
                    interleave = 2
                )
                continue
            }

            val resolved = DnsBootstrap.resolveHost(domain, preferIpv6)
            val resolvedIps = resolved.ips
            if (resolvedIps.isEmpty()) {
                LogUtil.w(
                    AppConfig.TAG,
                    "Bootstrap resolution failed for proxy host $domain (${resolved.source}: ${resolved.detail})"
                )
                continue
            }
            val logLine = "Resolved proxy host $domain via ${resolved.source}" +
                (resolved.provider?.let { " provider=$it" } ?: "") + ": ${resolvedIps.joinToString()}"
            if (resolved.source == DnsBootstrap.Source.SYSTEM) {
                LogUtil.w(AppConfig.TAG, logLine)
            } else {
                LogUtil.i(AppConfig.TAG, logLine)
            }

            item.ensureSockopt().domainStrategy = "UseIP"
            item.ensureSockopt().happyEyeballs = XrayConfig.OutboundBean.StreamSettingsBean.HappyEyeballsBean(
                prioritizeIPv6 = preferIpv6,
                interleave = 2
            )
            newHosts[domain] = if (resolvedIps.size == 1) {
                resolvedIps[0]
            } else {
                resolvedIps
            }
        }

        dns.hosts = newHosts
    }

    /**
     * Convert one profile object into one outbound object.
     */
    private fun convertProfile2Outbound(profileItem: ProfileItem): XrayConfig.OutboundBean? {
        return CoreOutboundBuilder.convert(profileItem)
    }

    //endregion


    //region routing related functions


    /**
     * Merge probe settings from all balancer strategies into the runtime config.
     */
    private fun applyObservability(xrayConfig: XrayConfig, strategies: List<BalancerStrategy>) {
        val allObsSelectors = strategies
            .mapNotNull { it.observatory?.subjectSelector }
            .flatten()
            .distinct()
        val obsTemplate = strategies.firstNotNullOfOrNull { it.observatory }
        if (obsTemplate != null && allObsSelectors.isNotEmpty()) {
            xrayConfig.observatory = XrayConfig.ObservatoryObject(
                subjectSelector = allObsSelectors,
                probeUrl = obsTemplate.probeUrl,
                probeInterval = obsTemplate.probeInterval,
                enableConcurrency = obsTemplate.enableConcurrency
            )
        }

        val allBurstSelectors = strategies
            .mapNotNull { it.burstObservatory?.subjectSelector }
            .flatten()
            .distinct()
        val burstTemplate = strategies.firstNotNullOfOrNull { it.burstObservatory }
        if (burstTemplate != null && allBurstSelectors.isNotEmpty()) {
            xrayConfig.burstObservatory = XrayConfig.BurstObservatoryObject(
                subjectSelector = allBurstSelectors,
                pingConfig = burstTemplate.pingConfig
            )
        }
    }

    /**
     * Configure routing domain strategy and append enabled user rules.
     */
    private fun configureRouting(
        configContext: CoreConfigContext,
        xrayConfig: XrayConfig,
        policyGroupBalancerTags: Map<String, String>
    ) {

        xrayConfig.routing.domainStrategy =
            MmkvManager.decodeSettingsString(AppConfig.PREF_ROUTING_DOMAIN_STRATEGY)
                ?: "AsIs"

        val rulesetItems = MmkvManager.decodeRoutingRulesets()
        rulesetItems?.forEach { key ->
            appendRoutingUserRule(configContext, key, xrayConfig, policyGroupBalancerTags)
        }
    }

    internal fun buildUserRule(item: RulesetItem, resolveUids: (List<String>) -> List<String>): XrayConfig.RoutingBean.RulesBean? {
        val rule = JsonUtil.fromJson(JsonUtil.toJson(item), XrayConfig.RoutingBean.RulesBean::class.java) ?: return null
        val packages = item.process.orEmpty()
        // Dropping only the process condition would apply the remaining conditions to every app.
        if (packages.isNotEmpty()) rule.process = resolveUids(packages).ifEmpty { return null }
        return rule
    }

    /**
     * Convert one rule item and append it to routing rules.
     */
    private fun appendRoutingUserRule(
        configContext: CoreConfigContext,
        item: RulesetItem?,
        xrayConfig: XrayConfig,
        policyGroupBalancerTags: Map<String, String>
    ) {
        val context = configContext.context
        if (item == null || !item.enabled) {
            return
        }

        val rule = buildUserRule(item) { packages ->
            if (SettingsManager.canUseProcessRouting()) PackageUidResolver.packageNamesToUids(context, packages)
            else emptyList()
        } ?: return

        // A geo tag the installed data does not carry makes the core refuse to start.
        rule.domain = GeoDataCodes.keepAvailableGeosite(
            rule.domain,
            GeoDataCodes.available(context, AppConfig.GEOSITE_DAT)
        )
        rule.ip = GeoDataCodes.keepAvailableGeoip(
            rule.ip,
            GeoDataCodes.available(context, AppConfig.GEOIP_DAT)
        )
        if (rule.domain == null && rule.ip == null && rule.port == null && rule.network == null
            && rule.protocol == null && rule.process == null && rule.inboundTag == null
        ) {
            LogUtil.w(AppConfig.TAG, "Ruleset '${item.remarks}' only matches absent geo data, skipping")
            return
        }

        // Replace specific geoip rules with the compact ext file only when it is
        // installed and carries the code; otherwise keep the plain geoip: entry.
        rule.ip = GeoDataCodes.rewriteGeoipToExt(
            rule.ip,
            GeoDataCodes.available(context, AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT)
        )

        val outboundTag = rule.outboundTag

        // Route rules targeting a custom policy-group tag should hit its balancer.
        policyGroupBalancerTags[outboundTag]?.let { balancerTag ->
            rule.outboundTag = null
            rule.balancerTag = balancerTag
        }

        // If the outbound tag is a custom one that failed to inject, fall back to proxy
        if (!outboundTag.isNullOrBlank()
            && outboundTag !in policyGroupBalancerTags
            && outboundTag !in AppConfig.BUILTIN_OUTBOUND_TAGS
            && xrayConfig.outbounds.none { it.tag == outboundTag }
        ) {
            LogUtil.w(AppConfig.TAG, "Outbound tag '$outboundTag' not found, falling back to '${AppConfig.TAG_PROXY}'")
            rule.outboundTag = AppConfig.TAG_PROXY
        }

        xrayConfig.routing.rules.add(rule)
    }


    /**
     * Build balancer and probe settings from one policy-group strategy value.
     */
    internal fun buildBalancerStrategy(
        strategyType: BalancerStrategyType,
        selector: List<String>,
        balancerTag: String = AppConfig.TAG_BALANCER,
        fallbackTag: String? = null,
    ): BalancerStrategy {
        val probeUrl = MmkvManager.decodeSettingsString(AppConfig.PREF_DELAY_TEST_URL)
            ?.takeIf { it.isNotBlank() } ?: AppConfig.DELAY_TEST_URL
        val leastPingInterval = decodeObservatoryDuration(AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL, AppConfig.OBSERVATORY_LEAST_PING_INTERVAL)
        val leastLoadInterval = decodeObservatoryDuration(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_INTERVAL, AppConfig.OBSERVATORY_LEAST_LOAD_INTERVAL)
        val leastLoadMethod = MmkvManager.decodeSettingsString(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_METHOD)
            ?.trim()
            ?.uppercase()
            ?.takeIf { it == "HEAD" || it == "GET" }
            ?: AppConfig.OBSERVATORY_LEAST_LOAD_METHOD
        val leastLoadSampling = decodeObservatorySampling()
        val leastLoadTimeout = decodeObservatoryDuration(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT, AppConfig.OBSERVATORY_LEAST_LOAD_TIMEOUT)
        val balancer = XrayConfig.RoutingBean.BalancerBean(
            tag = balancerTag,
            selector = selector,
            fallbackTag = fallbackTag,
            strategy = XrayConfig.RoutingBean.StrategyObject(type = strategyType.policyGroupType)
        )
        val observatory = if (strategyType.requiresObservatory || fallbackTag != null) {
            XrayConfig.ObservatoryObject(
                subjectSelector = selector,
                probeUrl = probeUrl,
                probeInterval = leastPingInterval,
                enableConcurrency = true
            )
        } else null
        val burstObservatory = if (strategyType.requiresBurstObservatory) {
            XrayConfig.BurstObservatoryObject(
                subjectSelector = selector,
                pingConfig = XrayConfig.BurstObservatoryObject.PingConfigObject(
                    destination = probeUrl,
                    httpMethod = leastLoadMethod,
                    interval = leastLoadInterval,
                    sampling = leastLoadSampling,
                    timeout = leastLoadTimeout
                )
            )
        } else null
        return BalancerStrategy(balancer, observatory, burstObservatory)
    }

    private fun decodeObservatoryDuration(key: String, default: String): String {
        val value = MmkvManager.decodeSettingsString(key)?.trim()
        return if (!value.isNullOrEmpty() && AppConfig.OBSERVATORY_DURATION_PATTERN.matches(value)) {
            value
        } else {
            default
        }
    }

    private fun decodeObservatorySampling(): Int {
        return MmkvManager.decodeSettingsString(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_SAMPLING)
            ?.trim()
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
            ?: AppConfig.OBSERVATORY_LEAST_LOAD_SAMPLING.toInt()
    }

    /**
     * Carry balancer data plus optional probe settings for later merge.
     */
    internal data class BalancerStrategy(
        val balancer: XrayConfig.RoutingBean.BalancerBean,
        val observatory: XrayConfig.ObservatoryObject? = null,
        val burstObservatory: XrayConfig.BurstObservatoryObject? = null,
    )

    //endregion
}
