// Run after the document's own scripts. Keep the page, its legend and any diagrams it already drew.
(function (failed, unsupported, limit) {
  const blocks = [];
  const hosts = new Set();
  const selector = '.mermaid, pre.language-mermaid, code.language-mermaid, [data-lang="mermaid"], pre';
  const declared = '.mermaid, .language-mermaid, [data-lang="mermaid"]';
  const plain = /^(?:(?:flowchart|graph)\s+(?:TD|TB|BT|LR|RL)\b|(?:sequenceDiagram|classDiagram|stateDiagram(?:-v2)?|erDiagram|gantt|mindmap|journey|pie|gitGraph|timeline|quadrantChart)\b)/;
  for (const node of document.querySelectorAll(selector)) {
    if (blocks.length >= 12) break;
    const host = node.parentElement && node.parentElement.tagName === 'PRE' ? node.parentElement : node;
    if (hosts.has(host) || host.querySelector('svg,canvas,img') || host.closest('[data-talaria-chart], [contenteditable=true]')) continue;
    if (node.textContent.length > limit) continue;
    const copy = node.cloneNode(true);
    for (const br of copy.querySelectorAll('br')) br.replaceWith(document.createTextNode('<br/>'));
    const text = copy.textContent.trim();
    if (!text || (!node.matches(declared) && (copy.children.length || !plain.test(text)))) continue;
    if (text.length > limit) continue;
    hosts.add(host);
    blocks.push({host, text});
  }
  if (!blocks.length) return [];

  // Leave the DOM intact until the engine is ready, including if the preview goes away mid-load.
  window.__talariaDrawCharts = async function () {
    delete window.__talariaDrawCharts;
    const style = document.createElement('style');
    style.textContent = [
      '[data-talaria-chart]{display:block!important;box-sizing:border-box;white-space:normal!important;max-width:100%!important;height:auto!important;overflow:visible!important}',
      '[data-talaria-chart] > svg{display:block!important;margin:auto;width:100%!important;max-width:100%!important;height:auto!important}',
      'html[data-talaria-fit] [data-talaria-chart] > svg{max-height:94vh!important}',
      '[data-talaria-chart] > pre{white-space:pre-wrap!important;overflow-wrap:anywhere;text-align:left;user-select:text}',
      '[data-talaria-chart] > [hidden], html[data-talaria-source] [data-talaria-chart] > svg{display:none!important}',
      'html[data-talaria-source] [data-talaria-chart] > pre{display:block!important}'
    ].join('\n');
    document.head.appendChild(style);
    for (const block of blocks) {
      block.host.setAttribute('data-talaria-chart', 'pending');
      const source = document.createElement('pre');
      source.textContent = block.text;
      block.host.textContent = '';
      block.host.appendChild(source);
      block.source = source;
    }

    const engine = window.mermaid;
    const available = engine && typeof engine.render === 'function';
    for (let i = 0; i < blocks.length; ++i) {
      const {host, source, text} = blocks[i];
      try {
        if (!available) throw new Error();
        engine.initialize({
          startOnLoad: false, securityLevel: 'strict', suppressErrorRendering: true,
          theme: getComputedStyle(document.documentElement).colorScheme === 'dark' ? 'dark' : 'default',
          fontFamily: 'sans-serif'
        });
        const result = await engine.render('talariaChart' + i, text);
        const template = document.createElement('template');
        template.innerHTML = result.svg;
        const svg = template.content.querySelector('svg');
        if (!svg) throw new Error();
        host.insertBefore(svg, source);
        source.hidden = true;
        host.setAttribute('data-talaria-chart', 'drawn');
      } catch (_) {
        const note = document.createElement('p');
        note.textContent = available ? failed : unsupported;
        host.insertBefore(note, source);
        host.setAttribute('data-talaria-chart', 'failed');
      }
    }
  };
  return blocks.map(block => block.text);
})
