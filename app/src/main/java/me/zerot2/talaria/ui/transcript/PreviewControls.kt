package me.zerot2.talaria.ui.transcript

import android.webkit.WebView
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.net.HermesJson

internal val previewConfirmations = setOf("click", "type", "press")

internal data class PreviewControlReview(val action: String, val label: String, val input: String?, val submit: Boolean)

internal class PreviewControls(private val view: WebView, private val reloadPage: () -> Unit) {
    private val pageKey = JsonPrimitive("talariaPreview-" + UUID.randomUUID())

    suspend fun act(params: JsonObject, confirm: suspend (PreviewControlReview) -> Boolean): JsonObject {
        val action = params.string("action") ?: return previewActionError("Missing preview action.")
        val ref = params.string("ref")
        val selector = params.string("selector")
        val text = params.string("text")
        val key = params.string("key")
        val submit = action == "type" && (params["submit"] as? JsonPrimitive)?.booleanOrNull == true
        if (params["vault"] != null || action !in actions ||
            (ref != null && ref.length > 100) || (selector != null && selector.length > 192)) {
            return previewActionError("Unsupported action or invalid preview target.")
        }
        if (action == "scroll" && ref == null && selector == null) return scrollPage(params)
        if (action == "reload") return reload()
        if (action == "type" && (text == null || text.length > 500 || text.any { it == '\u0000' })) {
            return previewActionError("Preview input must be at most 500 characters.")
        }
        if (action == "press" && key !in keys) return previewActionError("Unsupported preview key.")
        val review = action in previewConfirmations
        val command = buildJsonObject {
            put("action", if (review) "review" else action)
            put("operation", action)
            put("ref", ref)
            put("selector", selector)
            if (action == "pin" || action == "hold") put("text", text?.take(80))
            put("limit", (params.number("max") ?: 30).coerceIn(1, 60))
        }
        val result = evaluate(command) ?: return previewActionError("The preview is unavailable.")
        if (!review || (result["success"] as? JsonPrimitive)?.booleanOrNull != true) return result
        val target = result["target"] as? JsonObject ?: return previewActionError("Preview target is unavailable.")
        val label = target.string("label")?.take(120)?.ifBlank { target.string("selector") ?: target.string("role") }
            ?: return previewActionError("Preview target is unavailable.")
        val handle = target.string("ref") ?: return previewActionError("Preview target is unavailable.")
        if (!confirm(PreviewControlReview(action, label, if (action == "press") key else text, submit)) ||
            !view.hasWindowFocus()) return previewActionError("The preview action was not confirmed.")
        return evaluate(buildJsonObject {
            put("action", action)
            put("ref", handle)
            put("label", target.string("label"))
            put("identity", target.string("identity"))
            put("text", text)
            put("key", key)
            put("submit", submit)
        }) ?: previewActionError("The preview is unavailable.")
    }

    private fun reload(): JsonObject {
        val current = view.url?.substringBefore('#') ?: return previewActionError("No preview page is loaded.")
        if (!current.startsWith("data:") && current != "about:blank") return previewActionError("Only the current file preview can reload.")
        reloadPage()
        return buildJsonObject { put("success", true); put("acted", "reload") }
    }

    private companion object {
        val navigation = setOf("back", "forward", "reload")
        val actions = previewConfirmations + navigation +
            setOf("elements", "locate", "scroll", "hover", "pin", "hold", "unpin")
        val keys = setOf("Enter", "Escape", "Tab", "Backspace", "Delete", "ArrowUp", "ArrowDown", "ArrowLeft",
            "ArrowRight", "Home", "End", "PageUp", "PageDown", " ")
    }

    private suspend fun evaluate(command: JsonObject): JsonObject? {
        val reply = withTimeoutOrNull(800) {
            suspendCancellableCoroutine<String?> { answer ->
                val argument = command.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
                view.evaluateJavascript("($PREVIEW_CONTROL_SCRIPT)($pageKey, $argument)") {
                    if (answer.isActive) answer.resume(it)
                }
            }
        } ?: return null
        return runCatching { HermesJson.decodeFromString<JsonObject>(reply) }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun scrollPage(params: JsonObject): JsonObject {
        val offset = previewScroll(params) ?: return previewActionError("Unknown scroll direction.")
        val maximum = (view.contentHeight * view.scale - view.height).toInt().coerceAtLeast(0)
        val next = when (offset) {
            Int.MIN_VALUE -> 0
            Int.MAX_VALUE -> maximum
            else -> (view.scrollY + offset).coerceIn(0, maximum)
        }
        view.scrollTo(view.scrollX, next)
        return buildJsonObject {
            put("success", true)
            put("acted", "scrolled the page")
        }
    }
}

// Only fixed code runs in the main document. The selector is a JSON string and page values
// (including input values) are never inventoried. A confirmed click rechecks the exact node.
private val PREVIEW_CONTROL_SCRIPT = """
    (key, command) => {
        const buttons = 'button, a[href^="#"], [role="button"]';
        const fields = 'textarea, input:not([type]), input[type="text"], input[type="search"], input[type="email"], input[type="tel"], input[type="url"], input[type="number"]';
        const controls = buttons + ', ' + fields;
        let state = window[key];
        if (!state) {
            state = window[key] = {
                handles: new Map(), refs: new WeakMap(), next: 0, marks: new Map(), listening: false,
                fragments: [location.hash], historyIndex: 0
            };
            addEventListener('hashchange', () => {
                if (state.fragments[state.historyIndex] !== location.hash) {
                    state.fragments.splice(state.historyIndex + 1);
                    state.fragments.push(location.hash);
                    if (state.fragments.length > 50) state.fragments.shift();
                    state.historyIndex = state.fragments.length - 1;
                }
            });
        }
        const fail = error => ({ success: false, error });
        if (command.action === 'back' || command.action === 'forward') {
            const target = state.historyIndex + (command.action === 'back' ? -1 : 1);
            if (target < 0 || target >= state.fragments.length) return fail('There is no history entry in this preview.');
            state.historyIndex = target;
            location.hash = state.fragments[target];
            return {success:true, acted:command.action};
        }

        const visible = el => el && el.isConnected && el.ownerDocument === document &&
            el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible' &&
            !el.closest('[inert], [hidden], [aria-hidden="true"]');
        const actionable = el => visible(el) && el.matches(buttons) && !el.closest('iframe, input, textarea, select') &&
            !el.matches(':disabled, [aria-disabled="true"]') &&
            !(el.tagName === 'BUTTON' && el.form && el.type !== 'button') &&
            !(el.tagName === 'A' && (!(el.getAttribute('href') || '').startsWith('#') || el.target || el.hasAttribute('download')));
        const editable = el => visible(el) && el.matches(fields) && !el.readOnly &&
            !el.matches(':disabled, [aria-disabled="true"]') &&
            !/(password|one-time-code|cc-)/i.test(el.getAttribute('autocomplete') || '');
        const interactive = el => actionable(el) || editable(el);
        const label = el => (el.getAttribute('aria-label') || (el.labels && el.labels[0] && el.labels[0].innerText) ||
            (editable(el) && el.getAttribute('placeholder')) || el.innerText || '').trim().replace(/\s+/g, ' ').slice(0, 120);
        const identity = el => [el.tagName, el.id, el.getAttribute('href'), el.getAttribute('type'),
            el.getAttribute('name')].join('\n');
        const describe = el => {
            let ref = state.refs.get(el);
            if (!ref) {
                ref = key.slice(15) + '-' + (++state.next);
                state.refs.set(el, ref);
            }
            state.handles.delete(ref);
            state.handles.set(ref, el);
            if (state.handles.size > 160) state.handles.delete(state.handles.keys().next().value);
            const selector = el.id && window.CSS && CSS.escape ? '#' + CSS.escape(el.id) : undefined;
            return { ref, selector, role: editable(el) ? 'textbox' : (el.tagName === 'A' ? 'link' : 'button'), label: label(el) };
        };
        if (command.action === 'elements') {
            const elements = [];
            const nodes = document.querySelectorAll(controls);
            for (let i = 0; i < Math.min(nodes.length, 1000) && elements.length < command.limit; i++) {
                if (interactive(nodes[i])) elements.push(describe(nodes[i]));
            }
            return { success: true, elements };
        }
        const syncMarks = () => {
            state.marks.forEach((box, el) => {
                if (!el.isConnected) { box.remove(); state.marks.delete(el); return; }
                const rect = el.getBoundingClientRect();
                box.style.display = visible(el) && rect.bottom > 0 && rect.top < innerHeight &&
                    rect.right > 0 && rect.left < innerWidth ? 'block' : 'none';
                box.style.left = rect.left + 'px';
                box.style.top = rect.top + 'px';
                box.style.width = rect.width + 'px';
                box.style.height = rect.height + 'px';
            });
        };
        const mark = (el, caption) => {
            if (!visible(el) || state.marks.size >= 40 && !state.marks.has(el)) return;
            let box = state.marks.get(el);
            if (!box) {
                box = document.createElement('div');
                box.setAttribute('aria-hidden', 'true');
                box.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none;box-sizing:border-box;outline:2px solid #6c63ff';
                document.documentElement.appendChild(box);
                state.marks.set(el, box);
            }
            box.textContent = '';
            if (caption) {
                const tag = document.createElement('span');
                tag.style.cssText = 'display:inline-block;background:#2b225c;color:white;padding:2px 4px;font:12px sans-serif';
                tag.textContent = caption.slice(0, 80);
                box.appendChild(tag);
            }
            if (!state.listening) {
                state.listening = true;
                addEventListener('scroll', syncMarks, true);
                addEventListener('resize', syncMarks);
                new MutationObserver(records => {
                    if (records.some(record => !Array.from(state.marks.values()).some(mark => mark.contains(record.target)))) syncMarks();
                }).observe(document.body, {subtree:true, childList:true, attributes:true, characterData:true});
            }
        };
        if (command.action === 'hold') {
            const nodes = document.querySelectorAll(controls);
            for (let i = 0; i < Math.min(nodes.length, 1000) && state.marks.size < 40; i++) {
                const el = nodes[i], r = el.getBoundingClientRect();
                if (interactive(el) && r.bottom > 0 && r.top < innerHeight && r.right > 0 && r.left < innerWidth) mark(el, label(el));
            }
            syncMarks();
            return {success:true, acted:'annotated the visible controls'};
        }
        if (command.action === 'unpin' && !command.ref && !command.selector) {
            state.marks.forEach(box => box.remove());
            state.marks.clear();
            return {success:true, acted:'cleared annotations'};
        }
        let element;
        try {
            element = command.ref ? state.handles.get(command.ref) :
                (command.selector ? document.querySelector(command.selector) : null);
        } catch (_) {
            return fail('Invalid preview selector.');
        }
        if (!visible(element)) return fail('The preview element is no longer visible.');
        if (command.action === 'scroll') {
            element.scrollIntoView({ block: 'center', inline: 'nearest' });
            return { success: true, acted: 'scrolled to the element' };
        }
        if (command.action === 'locate') {
            const rect = element.getBoundingClientRect();
            const target = interactive(element) ? describe(element) : { label: label(element) };
            return { success: true, target, tag: element.tagName.toLowerCase(),
                point: { x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 } };
        }
        if (command.action === 'pin') {
            mark(element, command.text || label(element));
            syncMarks();
            return {success:true, acted:'annotated the element'};
        }
        if (command.action === 'unpin') {
            const mark = state.marks.get(element);
            if (mark) mark.remove();
            state.marks.delete(element);
            return {success:true, acted:'removed the annotation'};
        }
        if (command.action === 'hover') {
            element.dispatchEvent(new MouseEvent('mouseover', {bubbles:true}));
            element.dispatchEvent(new MouseEvent('mouseenter'));
            return {success:true, acted:'sent a hover event'};
        }
        const verb = command.action === 'review' ? command.operation : command.action;
        const eligible = verb === 'type' ? editable(element) : verb === 'press' ? interactive(element) : actionable(element);
        if (!eligible) return fail('This control does not support the requested action.');
        if (command.action === 'review') return {success:true, target:{...describe(element), identity:identity(element)}};
        if (label(element) !== command.label || identity(element) !== command.identity) {
            return fail('The preview element changed before confirmation.');
        }
        if (verb === 'click') {
            element.click();
        } else if (verb === 'type') {
            const proto = element.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
            Object.getOwnPropertyDescriptor(proto, 'value').set.call(element, command.text);
            element.dispatchEvent(new Event('input', {bubbles:true}));
            element.dispatchEvent(new Event('change', {bubbles:true}));
            if (command.submit && element.form) element.form.dispatchEvent(new Event('submit', {bubbles:true,cancelable:true}));
        } else if (verb === 'press') {
            const key = command.key;
            const proceed = element.dispatchEvent(new KeyboardEvent('keydown', {key,bubbles:true,cancelable:true}));
            if (proceed && actionable(element) && (key === 'Enter' || key === ' ')) {
                element.click();
            } else if (proceed && editable(element) && typeof element.selectionStart === 'number') {
                const start = element.selectionStart, end = element.selectionEnd;
                const length = element.value.length;
                if (key === 'Backspace' || key === 'Delete') {
                    const from = start === end && key === 'Backspace' ? Math.max(0, start - 1) : start;
                    const to = start === end && key === 'Delete' ? Math.min(length, end + 1) : end;
                    element.setRangeText('', from, to, 'start');
                    element.dispatchEvent(new Event('input', {bubbles:true}));
                } else {
                    const position = {Home:0, End:length, ArrowLeft:Math.max(0, start - 1), ArrowRight:Math.min(length, end + 1)}[key];
                    if (position !== undefined) element.setSelectionRange(position, position);
                }
            }
            element.dispatchEvent(new KeyboardEvent('keyup', {key,bubbles:true}));
        }
        return {success:true, acted:verb};

    }
""".trimIndent()
