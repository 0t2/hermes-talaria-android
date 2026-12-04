// Draws the diagram whose source the app put into the page as data. Part of Talaria, not of Mermaid.
(async function () {
  try {
    var source = JSON.parse(document.getElementById('source').textContent);
    var theme = JSON.parse(document.getElementById('theme').textContent);
    mermaid.initialize({
      startOnLoad: false,
      // No scripts, no click handlers and no HTML labels from the diagram's source.
      securityLevel: 'strict',
      theme: 'base',
      fontFamily: 'sans-serif',
      themeVariables: {
        darkMode: theme.dark,
        background: 'transparent',
        primaryColor: theme.card,
        primaryTextColor: theme.foreground,
        primaryBorderColor: theme.border,
        secondaryColor: theme.card,
        tertiaryColor: theme.card,
        lineColor: theme.mutedForeground,
        textColor: theme.foreground,
        mainBkg: theme.card,
        nodeBorder: theme.border,
        clusterBkg: 'transparent',
        clusterBorder: theme.border,
        titleColor: theme.foreground,
        edgeLabelBackground: theme.card,
        noteBkgColor: theme.card,
        noteTextColor: theme.foreground,
        noteBorderColor: theme.border,
        actorBkg: theme.card,
        actorBorder: theme.border,
        actorTextColor: theme.foreground,
        signalColor: theme.mutedForeground,
        signalTextColor: theme.foreground,
        labelBoxBkgColor: theme.card,
        labelTextColor: theme.foreground,
        pie1: theme.accent
      }
    });
    var drawn = await mermaid.render('diagram', source);
    document.getElementById('out').innerHTML = drawn.svg;
  } catch (e) {
    window.__error = String((e && e.message) || e || 'error');
  }
  window.__done = true;
})();
