import React from 'react';
import Layout from '@theme/Layout';
import ThemedImage from '@theme/ThemedImage';
import Link from '@docusaurus/Link';
import useBaseUrl from '@docusaurus/useBaseUrl';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import site from '../data/site.json';

const RELEASES = 'https://github.com/ghostlane-project/ghostlane/releases';
const FILE = `${RELEASES}/latest/download/`;

const WORDS = {
  en: {
    title: 'Ghostlane: an open-source VPN app',
    kicker: 'Open source VPN app',
    lead: 'A free VPN app for the servers your provider gives you, on phones, computers, TVs and routers.',
    download: 'Download',
    add: 'Add your servers',
    phone: 'The first screen of the app, “Add your servers”',
    who: 'Documentation',
    doors: [
      ['guide', 'For people', 'Install the app, add your servers, connect, and what to do when it does not work.'],
      ['providers', 'For providers', 'The button on your page, what the app reads from your list, and limits.'],
      ['dev', 'For builders', 'Build the app from source, and how its parts fit together.'],
    ],
    downloads: 'Download',
    systems: [
      ['iPhone and iPad', [['App Store', 'https://apps.apple.com/app/id6795355210']]],
      ['Android and Android TV', [['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app'], ['APK', `${FILE}Ghostlane-universal.apk`]]],
      ['Mac', [['Apple chips', `${FILE}Ghostlane-mac-arm64.dmg`], ['Intel', `${FILE}Ghostlane-mac-x64.dmg`]]],
      ['Windows', [['Installer', `${FILE}Ghostlane-win-x64.exe`]]],
      ['Linux', [['AppImage', `${FILE}Ghostlane-linux-x64.AppImage`]]],
      ['Routers and command line', [['All files', RELEASES]]],
    ],
    news: (v) => `New in ${v}`,
    all: 'All versions',
  },
  ru: {
    title: 'Ghostlane: VPN-приложение с открытым кодом',
    kicker: 'VPN с открытым кодом',
    lead: 'Бесплатное VPN-приложение для серверов вашего провайдера: на телефонах, компьютерах, телевизорах и роутерах.',
    download: 'Скачать',
    add: 'Добавить серверы',
    phone: 'Первый экран приложения, «Добавьте свои серверы»',
    who: 'Документация',
    doors: [
      ['guide', 'Для людей', 'Установить, добавить серверы, подключиться и что делать, если не работает.'],
      ['providers', 'Для провайдеров', 'Кнопка на вашей странице, что приложение читает из списка, лимиты.'],
      ['dev', 'Для разработчиков', 'Как собрать приложение из исходного кода. Страницы на английском.'],
    ],
    downloads: 'Скачать',
    systems: [
      ['iPhone и iPad', [['App Store', 'https://apps.apple.com/app/id6795355210']]],
      ['Android и Android TV', [['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app'], ['APK', `${FILE}Ghostlane-universal.apk`]]],
      ['Mac', [['Процессоры Apple', `${FILE}Ghostlane-mac-arm64.dmg`], ['Intel', `${FILE}Ghostlane-mac-x64.dmg`]]],
      ['Windows', [['Установщик', `${FILE}Ghostlane-win-x64.exe`]]],
      ['Linux', [['AppImage', `${FILE}Ghostlane-linux-x64.AppImage`]]],
      ['Роутеры и командная строка', [['Все файлы', RELEASES]]],
    ],
    news: (v) => `Новое в ${v}`,
    all: 'Все версии',
  },
};

export default function Home() {
  const { i18n: { currentLocale } } = useDocusaurusContext();
  const words = WORDS[currentLocale] ?? WORDS.en;
  const news = site.news[currentLocale];
  const phone = {
    dark: useBaseUrl(`/img/phone-dark-${currentLocale}.webp`),
    light: useBaseUrl(`/img/phone-light-${currentLocale}.webp`),
  };
  const icon = useBaseUrl('/img/icon.png');
  return (
    <Layout title={words.title} description={words.lead} wrapperClassName="gl-home">
      <main>
        <section className="container gl-hero">
          <div>
            <p className="gl-label">{words.kicker}</p>
            <h1><img src={icon} alt="" width="64" height="64" />Ghostlane</h1>
            <p className="gl-lead">{words.lead}</p>
            <p className="gl-actions">
              <a className="gl-button gl-button--fill" href="#download">{words.download}</a>
              {site.links.add && <Link className="gl-button" to={site.links.add}>{words.add}</Link>}
            </p>
          </div>
          <div className="gl-phone">
            <ThemedImage sources={phone} alt={words.phone} width="393" height="852" />
          </div>
        </section>

        <section className="container">
          <h2 className="gl-label">{words.who}</h2>
          <ul className="gl-cards gl-cards--three">
            {words.doors.filter(([section]) => site.links[section]).map(([section, name, text]) => (
              <li key={section}>
                <Link className="gl-card gl-card--link" to={site.links[section]}>
                  <h3>{name}</h3>
                  <p>{text}</p>
                </Link>
              </li>
            ))}
          </ul>
        </section>

        <section className="container" id="download">
          <h2 className="gl-label">{words.downloads}</h2>
          <ul className="gl-cards gl-cards--three">
            {words.systems.map(([name, files]) => (
              <li key={name} className="gl-card">
                <h3>{name}</h3>
                <p className="gl-files">
                  {files.map(([label, href]) => <a key={href} href={href}>{label}</a>)}
                </p>
              </li>
            ))}
          </ul>
        </section>

        {news && (
          <section className="container">
            <h2 className="gl-label">{words.news(news.version)}</h2>
            <div className="gl-card">
              <ul className="gl-news">
                {news.points.map((point) => <li key={point}>{point}</li>)}
              </ul>
              <p className="gl-files"><Link to={site.links['whats-new']}>{words.all}</Link></p>
            </div>
          </section>
        )}
      </main>
    </Layout>
  );
}
