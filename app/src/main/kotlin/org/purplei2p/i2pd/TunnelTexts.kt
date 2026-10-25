package org.purplei2p.i2pd

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.purplei2p.i2pd.config.DestinationUser
import org.purplei2p.i2pd.config.TunnelInfo
import org.purplei2p.i2pd.config.TunnelIssue
import org.purplei2p.i2pd.config.TunnelType

fun tunnelTypeLabel(type: TunnelType): Int = when (type) {
    TunnelType.CLIENT -> R.string.tunnel_type_client
    TunnelType.UDP_CLIENT -> R.string.tunnel_type_udpclient
    TunnelType.SOCKS -> R.string.tunnel_type_socks
    TunnelType.HTTP_PROXY -> R.string.tunnel_type_httpproxy
    TunnelType.SERVER -> R.string.tunnel_type_server
    TunnelType.HTTP -> R.string.tunnel_type_http
    TunnelType.IRC -> R.string.tunnel_type_irc
    TunnelType.UDP_SERVER -> R.string.tunnel_type_udpserver
    TunnelType.WEBSOCKS -> R.string.tunnel_type_websocks
    TunnelType.TORRENTS -> R.string.tunnel_type_torrents
}

@Composable
fun tunnelTypeText(info: TunnelInfo): String = info.type?.let { stringResource(tunnelTypeLabel(it)) } ?: (info.typeName ?: "?")

private val PARAM_LABELS = mapOf(
    "destination" to R.string.tparam_destination,
    "destinationport" to R.string.tparam_destinationport,
    "address" to R.string.tparam_address,
    "keys" to R.string.tparam_keys,
    "outproxy" to R.string.tparam_outproxy,
    "addresshelper" to R.string.tparam_addresshelper,
    "senduseragent" to R.string.tparam_senduseragent,
    "host" to R.string.tparam_host,
    "inport" to R.string.tparam_inport,
    "accesslist" to R.string.tparam_accesslist,
    "hostoverride" to R.string.tparam_hostoverride,
    "i2pheaders" to R.string.tparam_i2pheaders,
    "webircpassword" to R.string.tparam_webircpassword,
    "ssl" to R.string.tparam_ssl,
    "torrentsdir" to R.string.tparam_torrentsdir,
    "trackers" to R.string.tparam_trackers,
    "dht" to R.string.tparam_dht,
    "rpcport" to R.string.tparam_rpcport,
    "rpcaddress" to R.string.tparam_rpcaddress,
    "rpcauth" to R.string.tparam_rpcauth,
    "rpcuser" to R.string.tparam_rpcuser,
    "rpcpass" to R.string.tparam_rpcpass,
    "web" to R.string.tparam_web,
    "signaturetype" to R.string.tparam_signaturetype,
    "cryptotype" to R.string.tparam_cryptotype,
    "matchtunnels" to R.string.tparam_matchtunnels,
    "keepaliveinterval" to R.string.tparam_keepaliveinterval,
    "connecttimeout" to R.string.tparam_connecttimeout,
    "i2cp.closeIdleTime" to R.string.tparam_closeidletime,
    "i2cp.newDestOnResume" to R.string.tparam_newdestonresume,
    "gzip" to R.string.tparam_gzip,
    "datagramversion" to R.string.tparam_datagramversion,
    "maxwindow" to R.string.tparam_maxwindow,
    "enableuniquelocal" to R.string.tparam_enableuniquelocal,
    "dhtfile" to R.string.tparam_dhtfile,
    "rpcpath" to R.string.tparam_rpcpath,
    "inbound.length" to R.string.tparam_inbound_length,
    "inbound.quantity" to R.string.tparam_inbound_quantity,
    "outbound.length" to R.string.tparam_outbound_length,
    "outbound.quantity" to R.string.tparam_outbound_quantity,
    "inbound.lengthVariance" to R.string.tparam_inbound_variance,
    "outbound.lengthVariance" to R.string.tparam_outbound_variance,
    "i2cp.leaseSetType" to R.string.tparam_leaseset_type,
    "i2cp.leaseSetEncType" to R.string.tparam_leaseset_enc,
    "crypto.ratchet.inboundTags" to R.string.tparam_crypto_ratchet_tags,
    "crypto.tagsToSend" to R.string.tparam_crypto_tags,
    "explicitPeers" to R.string.tparam_explicit_peers,
    "trustedRouters" to R.string.tparam_trusted_routers,
    "inbound.randomKey" to R.string.tparam_inbound_random_key,
    "outbound.randomKey" to R.string.tparam_outbound_random_key,
    "latency.min" to R.string.tparam_latency_min,
    "latency.max" to R.string.tparam_latency_max,
    "i2cp.leaseSetAuthType" to R.string.tparam_leaseset_auth,
    "i2cp.leaseSetPrivKey" to R.string.tparam_leaseset_privkey,
    "i2p.streaming.initialAckDelay" to R.string.tparam_streaming_ack_delay,
    "i2p.streaming.maxOutboundSpeed" to R.string.tparam_streaming_out_speed,
    "i2p.streaming.maxInboundSpeed" to R.string.tparam_streaming_in_speed,
    "i2p.streaming.answerPings" to R.string.tparam_streaming_answer_pings,
    "i2p.streaming.profile" to R.string.tparam_streaming_profile,
    "i2p.streaming.maxConcurrentStreams" to R.string.tparam_streaming_max_streams,
    "i2p.streaming.maxConnsPerMinute" to R.string.tparam_streaming_conns_minute,
    "i2p.streaming.maxWindowSize" to R.string.tparam_streaming_window,
    "i2p.streaming.maxResends" to R.string.tparam_streaming_resends,
    "i2p.streaming.dontSign" to R.string.tparam_streaming_dont_sign,
)

@Composable
fun tunnelParamLabel(key: String, type: TunnelType): String = tunnelParamLabelRes(key, type)?.let { stringResource(it) } ?: key

/** The translated label of a tunnel parameter, null for keys the form does not know. */
internal fun tunnelParamLabelRes(key: String, type: TunnelType): Int? =
    if (key == "port") {
        if (type.kind == TunnelType.Kind.SERVER) R.string.tparam_port_server else R.string.tparam_port_client
    } else {
        PARAM_LABELS[key]
    }

/** One line describing where a tunnel listens and where it leads. */
fun tunnelSummary(info: TunnelInfo): String {
    val v = info.values
    return when (info.type?.kind) {
        TunnelType.Kind.CLIENT -> {
            val local = "${v["address"] ?: "127.0.0.1"}:${v["port"] ?: "?"}"
            val destination = v["destination"]?.let { dest -> v["destinationport"]?.takeIf { it != "0" }?.let { "$dest:$it" } ?: dest }
            if (destination != null) "$local → $destination" else local
        }
        TunnelType.Kind.SERVER -> "${v["keys"] ?: "?"} → ${v["host"] ?: "?"}:${v["port"] ?: "?"}"
        TunnelType.Kind.OTHER -> v["torrentsdir"].orEmpty()
        null -> ""
    }
}

@Composable
fun destinationUserText(user: DestinationUser): String = when {
    user.file != null -> user.name
    user.name == "httpproxy" -> stringResource(R.string.proxy_name_httpproxy)
    user.name == "socksproxy" -> stringResource(R.string.proxy_name_socksproxy)
    else -> user.name
}

@Composable
fun tunnelIssueText(issue: TunnelIssue): String = when (issue) {
    is TunnelIssue.InvalidLine -> stringResource(R.string.tissue_invalid_line, issue.file, issue.line + 1)
    is TunnelIssue.EntryOutsideSection -> stringResource(R.string.tissue_outside_section, issue.file, issue.key)
    is TunnelIssue.DuplicateSection -> stringResource(R.string.tissue_duplicate_section, issue.file, issue.section)
    is TunnelIssue.DuplicateKey -> stringResource(R.string.tissue_duplicate_key, issue.file, issue.section, issue.key)
    is TunnelIssue.MissingType -> stringResource(R.string.tissue_missing_type, issue.section)
    is TunnelIssue.UnknownType -> stringResource(R.string.tissue_unknown_type, issue.section, issue.type)
    is TunnelIssue.MissingParam -> stringResource(R.string.tissue_missing_param, issue.section, issue.key)
    is TunnelIssue.InvalidValue -> stringResource(R.string.tissue_invalid_value, issue.section, issue.key, issue.value)
    is TunnelIssue.PortConflict -> stringResource(R.string.tissue_port_conflict, issue.section, issue.port, issue.others.joinToString(", "))
    is TunnelIssue.UnreadKey -> stringResource(R.string.tissue_unread_key, issue.section, issue.key)
}

/** The tunnel an issue is about, null for issues of the whole file. */
val TunnelIssue.tunnel: String?
    get() = when (this) {
        is TunnelIssue.InvalidLine, is TunnelIssue.EntryOutsideSection -> null
        is TunnelIssue.DuplicateSection -> section
        is TunnelIssue.DuplicateKey -> section
        is TunnelIssue.MissingType -> section
        is TunnelIssue.UnknownType -> section
        is TunnelIssue.MissingParam -> section
        is TunnelIssue.InvalidValue -> section
        is TunnelIssue.PortConflict -> section
        is TunnelIssue.UnreadKey -> section
    }
