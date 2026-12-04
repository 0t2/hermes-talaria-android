const bridge = window.TalariaTerminal;
const container = document.getElementById("terminal");
const terminal = new Terminal({
  cursorBlink: true,
  fontFamily: "monospace",
  fontSize: 14,
  scrollback: 2500,
  theme: { background: "#171a1f", foreground: "#f4f4f4" },
});
const fit = new FitAddon.FitAddon();
terminal.loadAddon(fit);
terminal.open(container);

function tell(message) {
  bridge.postMessage(JSON.stringify(message));
}

terminal.onData(text => tell({ text }));
terminal.onResize(({ cols, rows }) => tell({ cols, rows }));
const resize = new ResizeObserver(() => fit.fit());
resize.observe(container);
fit.fit();

bridge.onmessage = event => {
  const message = JSON.parse(event.data);
  if (message.reset) {
    terminal.reset();
    return;
  }
  if (Number.isInteger(message.readId)) {
    const buffer = terminal.buffer.active;
    const total = buffer.length;
    const start = Math.max(0, Math.min(message.start ?? buffer.viewportY, total));
    const end = Math.min(start + Math.max(1, Math.min(message.count ?? terminal.rows, 200)), total);
    const lines = [];
    let size = 0;
    for (let line = start; line < end; line++) {
      const text = buffer.getLine(line)?.translateToString(true) ?? "";
      size += text.length + 1;
      if (size > 24000) break;
      lines.push(text);
    }
    tell({ readId: message.readId, result: {
      total_lines: total, start, end: start + lines.length, viewport_rows: terminal.rows,
      cursor_row: buffer.baseY + buffer.cursorY, text: lines.join("\n").trimEnd()
    }});
    return;
  }
  const data = Uint8Array.from(atob(message.bytes), byte => byte.charCodeAt(0));
  terminal.write(data, () => tell({ received: true }));
};
tell({ ready: true, cols: terminal.cols, rows: terminal.rows });
