// The search page is the search plugin's own, with no landmark around its field.
export function onRouteDidUpdate({ location }) {
  if (!/\/search\/?$/.test(location.pathname)) return;
  let tries = 20;
  const mark = () => {
    const field = document.querySelector('main input[type="search"]');
    if (field) (field.closest('form') ?? field.parentElement).setAttribute('role', 'search');
    else if ((tries -= 1) > 0) setTimeout(mark, 100);
  };
  setTimeout(mark, 0);
}
