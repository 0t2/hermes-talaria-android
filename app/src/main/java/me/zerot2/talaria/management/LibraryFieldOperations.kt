package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val libraryFieldOperations = listOf(
    Operation(R.string.review_filter_stored_chats, Method.GET, "/api/sessions", listOf(
        Field("limit", R.string.review_field_limit, Input.Integer, required = false),
        Field("offset", R.string.review_field_offset, Input.Integer, required = false),
        Field("min_messages", R.string.review_field_min_messages, Input.Integer, required = false),
        Field("archived", R.string.review_field_archived, required = false),
        Field("order", R.string.review_field_order, required = false),
        Field("source", R.string.review_field_source, required = false),
        Field("sources", R.string.review_field_sources, required = false),
        Field("exclude_sources", R.string.review_field_exclude_sources, required = false),
        Field("cwd_prefix", R.string.review_field_cwd_prefix, required = false),
        Field("full", R.string.review_field_full, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.review_search_by_text_and_source, Method.GET, "/api/sessions/search", listOf(
        Field("q", R.string.review_field_q, required = false),
        Field("limit", R.string.review_field_limit, Input.Integer, required = false),
        Field("source", R.string.review_field_source, required = false),
        Field("sources", R.string.review_field_sources, required = false),
        Field("exclude_sources", R.string.review_field_exclude_sources, required = false),
    ), confidential = true),
    Operation(R.string.review_read_chat_details, Method.GET, "/api/sessions/{session_id}", listOf(
        Field("session_id", R.string.review_field_session_id),
    ), confidential = true),
    Operation(R.string.review_read_a_message_page, Method.GET, "/api/sessions/{session_id}/messages", listOf(
        Field("session_id", R.string.review_field_session_id),
        Field("limit", R.string.review_field_limit, Input.Integer, required = false),
        Field("offset", R.string.review_field_offset, Input.Integer, required = false),
        Field("order", R.string.review_field_order, required = false),
        Field("include_compacted", R.string.review_field_include_compacted, Input.Boolean, required = false),
        Field("inline_images", R.string.review_field_inline_images, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.review_change_chat_visibility_or_flags, Method.PATCH, "/api/sessions/{session_id}", listOf(
        Field("session_id", R.string.review_field_session_id),
        Field("title", R.string.review_field_title, required = false),
        Field("archived", R.string.review_field_archived, Input.Boolean, required = false),
        Field("hidden", R.string.review_field_hidden, Input.Boolean, required = false),
        Field("pinned", R.string.review_field_pinned, Input.Boolean, required = false),
        Field("unread", R.string.review_field_unread, Input.Boolean, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.review_browse_the_gateway_session_picker, Method.RPC, "session.list", listOf(
        Field("title", R.string.review_field_title, required = false),
        Field("limit", R.string.review_field_limit, Input.Integer, required = false),
        Field("include_hidden", R.string.review_field_include_hidden, Input.Boolean, required = false),
        Field("scope", R.string.review_field_scope, required = false),
        Field("workspace", R.string.review_field_workspace, required = false),
        Field("picker", R.string.review_field_picker, Input.Boolean, required = false),
        Field("query", R.string.review_field_query, required = false),
        Field("cursor", R.string.review_field_cursor, required = false),
    ), confidential = true),
    Operation(R.string.review_media_headers, Method.HEAD, "/api/files/stream", listOf(
        Field("path", R.string.parity_f_path),
        Field("session_id", R.string.review_field_session_id, required = false),
    ), confidential = true),
)
