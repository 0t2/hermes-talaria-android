package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalPairingOperations = listOf(
    Operation(R.string.parity_pairing_requests_and_approved_users, Method.GET, "/api/pairing", confidential = true),
    Operation(R.string.parity_approve_pairing_code, Method.POST, "/api/pairing/approve", listOf(
        Field("platform", R.string.parity_f_platform),
        Field("code", R.string.parity_f_code, Input.Secret, required = false),
        Field("request_id", R.string.parity_f_request_id, Input.Secret, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_revoke_paired_user, Method.POST, "/api/pairing/revoke", listOf(
        Field("platform", R.string.parity_f_platform),
        Field("user_id", R.string.parity_f_user_id),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_clear_pending_pairings, Method.POST, "/api/pairing/clear-pending", confidential = true),
    Operation(R.string.parity_messaging_configuration_signature, Method.GET, "/api/messaging/platforms/signature", confidential = true),
    Operation(R.string.parity_install_messaging_platform, Method.POST, "/api/messaging/catalog/{name}/install", listOf(
        Field("name", R.string.parity_f_name),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_linked_relay_accounts, Method.GET, "/api/messaging/relay", hostWide = true, confidential = true),
    Operation(R.string.parity_request_relay_account_link, Method.POST, "/api/messaging/relay/{platform}/link", listOf(
        Field("platform", R.string.parity_f_platform),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_relay_link_status, Method.GET, "/api/messaging/relay/link/{code}", listOf(
        Field("code", R.string.parity_f_code),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_unlink_relay_account, Method.DELETE, "/api/messaging/relay/{platform}/accounts/{platform_user_id}", listOf(
        Field("platform", R.string.parity_f_platform),
        Field("platform_user_id", R.string.parity_f_platform_user_id),
    ), hostWide = true, confidential = true),
)
