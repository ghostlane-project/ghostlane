import React from 'react';
import clsx from 'clsx';
import Link from '@docusaurus/Link';

// One file answers for both languages on GitHub Pages, so it speaks both.
export default function NotFoundContent({ className }) {
  return (
    <main className={clsx('gl-404 container', className)}>
      <p className="gl-label">404</p>
      <h1>No such page</h1>
      <p>The address may have changed with a new version.</p>
      <p lang="ru">Такой страницы нет. Возможно, с новой версией адрес изменился.</p>
      <p className="gl-actions">
        <Link className="gl-button gl-button--fill" to="pathname:///">Home</Link>
        <Link className="gl-button" to="pathname:///ru/">
          <span lang="ru">На главную по-русски</span>
        </Link>
      </p>
    </main>
  );
}
