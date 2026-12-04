// Sets the formula whose LaTeX source the app put into the page as data. Part of Talaria, not of KaTeX.
(function () {
  try {
    var source = JSON.parse(document.getElementById('source').textContent);
    // throwOnError: a formula KaTeX cannot read is reported, and the app shows its source instead.
    katex.render(source, document.getElementById('out'), { displayMode: true, throwOnError: true, trust: false, strict: 'ignore' });
  } catch (e) {
    window.__error = String((e && e.message) || e || 'error');
  }
  window.__done = true;
})();
