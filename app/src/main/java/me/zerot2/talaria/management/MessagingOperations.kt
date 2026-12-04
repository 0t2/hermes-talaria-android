package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val messagingOperations = listOf(
    Operation(R.string.native_platforms, Method.GET, "/api/messaging/platforms", confidential = true),
    Operation(R.string.native_platform_settings, Method.PUT, "/api/messaging/platforms/{platform_id}", listOf(
        Field("platform_id", R.string.native_field_platform_id),
        Field("enabled", R.string.native_field_enabled, type = Input.Boolean, initial = "true"),
        Field("env", R.string.native_field_env, type = Input.SecretProperties, required = false),
    ), confidential = true),
    Operation(R.string.native_platform_test, Method.POST, "/api/messaging/platforms/{platform_id}/test", listOf(
        Field("platform_id", R.string.native_field_platform_id),
    )),
    Operation(R.string.native_telegram_pair, Method.POST, "/api/messaging/telegram/onboarding/start", listOf(
        Field("bot_name", R.string.native_field_bot_name, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.native_telegram_status, Method.GET, "/api/messaging/telegram/onboarding/{pairing_id}", listOf(
        Field("pairing_id", R.string.native_field_pairing_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.native_telegram_apply, Method.POST, "/api/messaging/telegram/onboarding/{pairing_id}/apply", listOf(
        Field("pairing_id", R.string.native_field_pairing_id),
        Field("allowed_user_ids", R.string.native_field_allowed_user_ids, type = Input.Lines),
    ), confidential = true),
    Operation(R.string.native_telegram_cancel, Method.DELETE, "/api/messaging/telegram/onboarding/{pairing_id}", listOf(
        Field("pairing_id", R.string.native_field_pairing_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.native_whatsapp_pair, Method.POST, "/api/messaging/whatsapp/onboarding/start", listOf(
        Field("mode", R.string.native_field_mode, initial = "bot", options = listOf("bot", "self-chat")),
        Field("allowed_users", R.string.native_field_allowed_users, required = false),
    ), confidential = true),
    Operation(R.string.native_whatsapp_status, Method.GET, "/api/messaging/whatsapp/onboarding/{pairing_id}", listOf(
        Field("pairing_id", R.string.native_field_pairing_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.native_whatsapp_apply, Method.POST, "/api/messaging/whatsapp/onboarding/{pairing_id}/apply", listOf(
        Field("pairing_id", R.string.native_field_pairing_id),
        Field("mode", R.string.native_field_mode, initial = "bot", options = listOf("bot", "self-chat")),
        Field("allowed_users", R.string.native_field_allowed_users, required = false),
    ), confidential = true),
    Operation(R.string.native_whatsapp_cancel, Method.DELETE, "/api/messaging/whatsapp/onboarding/{pairing_id}", listOf(
        Field("pairing_id", R.string.native_field_pairing_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.native_webhooks, Method.GET, "/api/webhooks"),
    Operation(R.string.native_webhook_enable, Method.POST, "/api/webhooks/enable"),
    Operation(R.string.native_webhook_create, Method.POST, "/api/webhooks", listOf(
        Field("name", R.string.native_field_name),
        Field("prompt", R.string.native_field_prompt),
        Field("description", R.string.native_field_description, required = false),
        Field("events", R.string.native_field_events, type = Input.Lines, required = false),
        Field("deliver", R.string.native_field_deliver, initial = "log"),
        Field("signature", R.string.native_field_signature, initial = "generic", options = listOf("generic", "github", "gitlab", "linear")),
        Field("secret", R.string.native_field_secret, type = Input.Secret, required = false),
    ), confidential = true),
    Operation(R.string.native_webhook_toggle, Method.PUT, "/api/webhooks/{name}/enabled", listOf(
        Field("name", R.string.native_field_name),
        Field("enabled", R.string.native_field_enabled, type = Input.Boolean, initial = "true"),
    )),
    Operation(R.string.native_webhook_delete, Method.DELETE, "/api/webhooks/{name}", listOf(
        Field("name", R.string.native_field_name),
    )),
)
