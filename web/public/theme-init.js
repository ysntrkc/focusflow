// Applies the per-device theme before the first paint so a forced light or dark theme does not
// flash the other one. Mirrors src/theme/theme.ts (key focusflow.theme). External, not inline,
// because the desktop CSP allows only 'self' scripts.
;(function () {
  var preference = 'system'
  try {
    var stored = window.localStorage.getItem('focusflow.theme')
    if (stored === 'light' || stored === 'dark') preference = stored
  } catch {
    // Storage unavailable: follow the OS.
  }
  var dark =
    preference === 'dark' ||
    (preference === 'system' &&
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(prefers-color-scheme: dark)').matches)
  var theme = dark ? 'dark' : 'light'
  document.documentElement.setAttribute('data-theme', theme)
  document.documentElement.style.colorScheme = theme
})()
