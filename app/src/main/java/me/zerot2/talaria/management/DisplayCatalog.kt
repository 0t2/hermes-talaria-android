package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalDisplayOperations = listOf(
    Operation(R.string.parity_dashboard_themes, Method.GET, "/api/dashboard/themes"),
    Operation(R.string.parity_set_dashboard_theme, Method.PUT, "/api/dashboard/theme", listOf(
        Field("name", R.string.parity_f_name),
    )),
    Operation(R.string.parity_dashboard_font, Method.GET, "/api/dashboard/font"),
    Operation(R.string.parity_set_dashboard_font, Method.PUT, "/api/dashboard/font", listOf(
        Field("font", R.string.parity_f_font),
    )),
    Operation(R.string.parity_dashboard_interface_preferences, Method.GET, "/api/ui-preferences", hostWide = true),
    Operation(R.string.parity_change_dashboard_interface_preferences, Method.PATCH, "/api/ui-preferences", listOf(
        Field("values", R.string.parity_f_values, Input.Object, required = false),
        Field("seed", R.string.parity_f_seed, Input.Boolean, required = false),
    ), hostWide = true),
    Operation(R.string.parity_choose_display_sandbox_image, Method.RPC, "display.switchSandboxImage", listOf(
        Field("approve", R.string.parity_f_approve, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_install_display_service, Method.RPC, "display.install"),
)
