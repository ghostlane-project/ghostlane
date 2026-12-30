import React, { useEffect, useState } from 'react';
import Layout from '@theme/Layout';
import Head from '@docusaurus/Head';
import Link from '@docusaurus/Link';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import { addLink } from '../add-link.mjs';

// Where a provider's button leads when it can hold a web address only.
const WORDS = {
  en: {
    title: 'Add servers to Ghostlane',
    about: 'Opens the server list you were given in the Ghostlane app.',
    from: (host) => <>The list comes from <b>{host}</b>.</>,
    ready: 'Your link is ready.',
    open: 'Open in Ghostlane',
    copy: 'Copy the address',
    copied: 'Copied',
    first: 'No app yet?',
    install: 'Install it, come back to this page and press the button again.',
    stores: [['App Store', 'https://apps.apple.com/app/id6795355210'], ['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app']],
    other: 'Android file, Windows, Mac, Linux, TV',
    stuck: 'Nothing opens?',
    by: 'Open this page in your browser: a messenger’s own window sometimes keeps apps closed. Or copy the address, press + in the app and choose Paste a link.',
    kept: 'What stands after # in the address of this page stays in your browser and is not sent to this site.',
    nothing: 'This link carries nothing to add. Ask for a new one where you got it.',
  },
  ru: {
    title: 'Добавить серверы в Ghostlane',
    about: 'Открывает в приложении Ghostlane список серверов, который вам дали.',
    from: (host) => <>Список с адреса <b>{host}</b>.</>,
    ready: 'Ссылка готова.',
    open: 'Открыть в Ghostlane',
    copy: 'Скопировать адрес',
    copied: 'Скопировано',
    first: 'Приложения ещё нет?',
    install: 'Установите его, вернитесь на эту страницу и нажмите кнопку ещё раз.',
    stores: [['App Store', 'https://apps.apple.com/app/id6795355210'], ['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app']],
    other: 'Файл для Android, Windows, Mac, Linux, телевизор',
    stuck: 'Ничего не открывается?',
    by: 'Откройте эту страницу в браузере: окно внутри мессенджера иногда не пускает в приложения. Или скопируйте адрес, нажмите + в приложении и выберите «Вставить ссылку».',
    kept: 'То, что стоит в адресе этой страницы после #, остаётся в вашем браузере и на сайт не отправляется.',
    nothing: 'В этой ссылке нечего добавлять. Попросите новую там, где взяли эту.',
  },
  fa: {
    title: 'افزودن سرورها به Ghostlane',
    about: 'فهرست سروری را که به شما داده‌اند در برنامهٔ Ghostlane باز می‌کند.',
    from: (host) => <>فهرست از <b dir="ltr">{host}</b> می‌آید.</>,
    ready: 'پیوند شما آماده است.',
    open: 'باز کردن در Ghostlane',
    copy: 'کپی نشانی',
    copied: 'کپی شد',
    first: 'هنوز برنامه را ندارید؟',
    install: 'نصبش کنید، به این صفحه برگردید و دوباره دکمه را بزنید.',
    stores: [['App Store', 'https://apps.apple.com/app/id6795355210'], ['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app']],
    other: 'فایل اندروید، Windows، ‏Mac، ‏Linux، تلویزیون',
    stuck: 'چیزی باز نمی‌شود؟',
    by: 'این صفحه را در مرورگر باز کنید: پنجرهٔ داخل پیام‌رسان گاهی برنامه‌ها را باز نمی‌کند. یا نشانی را کپی کنید، در برنامه + را بزنید و «چسباندن پیوند» را انتخاب کنید.',
    kept: 'آنچه در نشانی این صفحه بعد از # آمده در مرورگر شما می‌ماند و به این سایت فرستاده نمی‌شود.',
    nothing: 'این پیوند چیزی برای افزودن ندارد. از همان جایی که گرفته‌اید پیوند تازه بخواهید.',
  },
};

export default function Add() {
  const { i18n: { currentLocale } } = useDocusaurusContext();
  const words = WORDS[currentLocale] ?? WORDS.en;
  // Undefined until the browser has read its address: the page is built without one.
  const [link, setLink] = useState();
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    const read = () => { setLink(addLink(window.location.hash)); setCopied(false); };
    read();
    window.addEventListener('hashchange', read);
    return () => window.removeEventListener('hashchange', read);
  }, []);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(link.text);
      setCopied(true);
    } catch {
      window.prompt(words.copy, link.text);
    }
  };
  return (
    <Layout title={words.title} description={words.about} wrapperClassName="gl-home">
      <Head>
        <meta name="robots" content="noindex" />
        <meta name="referrer" content="no-referrer" />
      </Head>
      <main className="container gl-add">
        <h1>{words.title}</h1>
        {link === null && <p className="gl-lead" role="status">{words.nothing}</p>}
        {link && (
          <>
            <p className="gl-lead">{link.host ? words.from(link.host) : words.ready}</p>
            <p className="gl-actions">
              <a className="gl-button gl-button--fill" href={link.open}>{words.open}</a>
              <button type="button" className="gl-button" onClick={copy} aria-live="polite">{copied ? words.copied : words.copy}</button>
            </p>
          </>
        )}
        <div className="gl-card">
          <h2>{words.first}</h2>
          <p>{words.install}</p>
          <p className="gl-files">
            {words.stores.map(([name, href]) => <a key={href} href={href}>{name}</a>)}
            <Link to="/guide/install/">{words.other}</Link>
          </p>
        </div>
        {link && (
          <div className="gl-card">
            <h2>{words.stuck}</h2>
            <p>{words.by}</p>
          </div>
        )}
        <p className="gl-kept">{words.kept}</p>
      </main>
    </Layout>
  );
}
