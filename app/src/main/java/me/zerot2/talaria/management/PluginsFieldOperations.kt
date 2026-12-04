package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val pluginsFieldOperations = listOf(
    Operation(R.string.review_create_a_local_skill, Method.POST, "/api/skills", listOf(
        Field("name", R.string.review_field_name),
        Field("content", R.string.review_field_content),
        Field("category", R.string.review_field_category, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.review_edit_skill_content, Method.PUT, "/api/skills/content", listOf(
        Field("name", R.string.review_field_name),
        Field("content", R.string.review_field_content),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.review_filter_the_skill_catalog, Method.GET, "/api/skills/hub/search", listOf(
        Field("q", R.string.review_field_q, required = false),
        Field("source", R.string.review_field_source, required = false),
        Field("limit", R.string.review_field_limit, Input.Integer, required = false),
    ), confidential = true),
)
