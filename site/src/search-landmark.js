// The search page is the search plugin's own: it has no landmarks, and its
// field is named in English in every language.
export function onRouteDidUpdate({ location }) {
  if (!/\/search\/?$/.test(location.pathname)) return;
  let tries = 30;
  const mark = () => {
    const field = document.querySelector('.main-wrapper input[type="search"]');
    if (field) {
      field.parentElement.setAttribute('role', 'search');
      field.closest('.main-wrapper').setAttribute('role', 'main');
      if (document.documentElement.lang === 'ru') field.setAttribute('aria-label', 'Поиск');
    } else if ((tries -= 1) > 0) setTimeout(mark, 100);
  };
  setTimeout(mark, 0);
}
