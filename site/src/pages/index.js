import React, { useEffect, useState } from 'react';
import Layout from '@theme/Layout';
import Head from '@docusaurus/Head';
import ThemedImage from '@theme/ThemedImage';
import Link from '@docusaurus/Link';
import useBaseUrl from '@docusaurus/useBaseUrl';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import site from '../data/site.json';
import { TITLES, number, times } from '../speed-shared.mjs';

const RELEASES = 'https://github.com/ghostlane-project/ghostlane/releases';
const FILE = `${RELEASES}/latest/download/`;

// The app's own icons: sharedUI/.../ui/icons/PkIcons.kt (Material, 24 by 24).
const ICONS = {
  Input: 'M21 3.01H3c-1.1 0-2 .9-2 2V9h2V4.99h18v14.03H3V15H1v4.01c0 1.1.9 1.98 2 1.98h18c1.1 0 2-.88 2-1.98v-14c0-1.11-.9-2-2-2zM11 16l4-4-4-4v3H1v2h10v3zM21 3.01H3c-1.1 0-2 .9-2 2V9h2V4.99h18v14.03H3V15H1v4.01c0 1.1.9 1.98 2 1.98h18c1.1 0 2-.88 2-1.98v-14c0-1.11-.9-2-2-2zM11 16l4-4-4-4v3H1v2h10v3z',
  MeetingRoom: 'M20,19h-1V5c0-0.55-0.45-1-1-1h-4c0-0.55-0.45-1-1-1H6C5.45,3,5,3.45,5,4v15H4c-0.55,0-1,0.45-1,1s0.45,1,1,1h9 c0.55,0,1-0.45,1-1V6h3v14c0,0.55,0.45,1,1,1h2c0.55,0,1-0.45,1-1S20.55,19,20,19z M11,13L11,13c-0.55,0-1-0.45-1-1v0 c0-0.55,0.45-1,1-1h0c0.55,0,1,0.45,1,1v0C12,12.55,11.55,13,11,13z',
  Bolt: 'M11,21h-1l1-7H7.5c-0.88,0-0.33-0.75-0.31-0.78C8.48,10.94,10.42,7.54,13.01,3h1l-1,7h3.51c0.4,0,0.62,0.19,0.4,0.66 C12.97,17.55,11,21,11,21z',
  SwapVert: 'M16 17.01V10h-2v7.01h-3L15 21l4-3.99h-3zM9 3L5 6.99h3V14h2V6.99h3L9 3z',
  Shield: 'M12,2L4,5v6.09c0,5.05,3.41,9.76,8,10.91c4.59-1.15,8-5.86,8-10.91V5L12,2z M18,11.09c0,4-2.55,7.7-6,8.83 c-3.45-1.13-6-4.82-6-8.83v-4.7l6-2.25l6,2.25V11.09z',
  Apps: 'M4 8h4V4H4v4zm6 12h4v-4h-4v4zm-6 0h4v-4H4v4zm0-6h4v-4H4v4zm6 0h4v-4h-4v4zm6-10v4h4V4h-4zm-6 4h4V4h-4v4zm6 6h4v-4h-4v4zm0 6h4v-4h-4v4z',
};

const WORDS = {
  en: {
    title: 'Ghostlane: an open-source VPN app',
    kicker: 'Open source VPN app',
    lead: 'A free VPN app for the servers your provider gives you, on phones, computers, TVs and routers.',
    download: 'Download',
    add: 'Add your servers',
    phone: 'The app connected to a server in Germany, with a list of countries under it',
    story: {
      head: 'A country for every service',
      text: 'YouTube through Finland, Claude through the Netherlands, your bank directly, all in one connection. The servers of any list will do: press a service and choose its country.',
      links: [['How to set it up', '/guide/services/'], ['For providers: groups of your own', '/providers/groups/']],
      card: 'The card Services by country: each service with its icon and its country',
      ways: 'The countries for YouTube with the time each answers in',
    },
    gets: 'What you get',
    cards: [
      ['Input', 'Any list opens', 'A link, a QR code or a file, also one made for another app.'],
      ['MeetingRoom', 'Hides in a video call', 'olcRTC carries the tunnel inside a call on a meeting service.'],
      ['Bolt', 'Smart connect', 'When one protocol or server is blocked, the app takes another.'],
      ['SwapVert', 'Your rules', 'One country’s sites direct, only blocked sites through the tunnel, or a server for each kind of site.'],
      ['Shield', 'Kill switch', 'Holds traffic back while the VPN is down, on Android, iPhone, Mac, Windows and Linux.'],
      ['Apps', 'One app for every protocol', 'VLESS Reality, XHTTP, WebTunnel, Hysteria2, TUIC, AnyTLS, Trojan, Shadowsocks, VMess, WireGuard, AmneziaWG, MASQUE and olcRTC.'],
    ],
    who: 'Start here',
    doors: [
      ['guide', 'Users', 'Install the app, add your servers, connect, and what to do when it does not work.'],
      ['routers', 'Routers and servers', 'Keenetic, ASUS, OpenWrt, MikroTik, a Linux server or Docker: the whole home behind one connection.'],
      ['providers', 'Providers', 'The button on your page, what the app reads from your list, and limits.'],
      ['dev', 'Developers', 'Build the app from source, and how its parts fit together.'],
    ],
    speed: {
      head: 'Measured',
      lists: (m) => `MB of memory with a list of ${m.sites} million sites`,
      open: (m) => `MB of memory with ${m.connections} connections open`,
      lead: 'faster in one download than the best of three other engines',
      middle: (n) => `the middle of ${n} protocols`,
      best: (engine, value) => `the best of the other engines: ${value}, ${engine}`,
      where: (v) => `Ghostlane ${v}, its engine on Linux.`,
      more: 'All the benchmarks',
    },
    faq: 'Questions and answers',
    questions: [
      ['Where do I get servers?', 'From a provider. The app has no servers of its own.', '/guide/add-servers/', 'Add your servers'],
      ['Can I put it on my router?', 'Yes: Keenetic, ASUS with Merlin firmware, OpenWrt and MikroTik. The whole home then uses the VPN.', '/routers/start/', 'Ghostlane on a router'],
      ['Do I have to pay?', 'The app is free and open source, with nothing to buy in it. Whether your provider charges is between you and the provider.', '/guide/features/', 'What the app does'],
      ['Will a list made for another app work?', 'Usually yes. The app reads links and whole configs of Xray, sing-box (JSON) and Clash (YAML), by address, as pasted text or as a file.', '/guide/add-servers/#what-a-list-may-hold', 'What a list may hold'],
      ['Connected, but nothing opens?', 'Try another server or protocol, refresh the list and check the routing.', '/guide/troubleshooting/', 'If something does not work'],
      ['What does the app collect?', 'There is no account and no analytics.', '/guide/privacy/', 'Privacy'],
      ['How do I remove it?', 'As any other app. On a Mac or Linux, turn the kill switch off first.', '/guide/troubleshooting/#how-to-remove', 'How to remove'],
    ],
    downloads: 'Download',
    systems: [
      ['iPhone and iPad', [['App Store', 'https://apps.apple.com/app/id6795355210']]],
      ['Android and Android TV', [['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app'], ['APK', `${FILE}Ghostlane-universal.apk`]]],
      ['Mac', [['Apple chips', `${FILE}Ghostlane-mac-arm64.dmg`], ['Intel', `${FILE}Ghostlane-mac-x64.dmg`]]],
      ['Windows', [['Installer', `${FILE}Ghostlane-win-x64.exe`]]],
      ['Linux', [['AppImage', `${FILE}Ghostlane-linux-x64.AppImage`]]],
      ['Routers and command line', [['How to install', '/routers/start/'], ['All files', RELEASES]]],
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
    phone: 'Приложение подключено к серверу в Германии, ниже список стран',
    story: {
      head: 'Каждому сервису своя страна',
      text: 'YouTube через Финляндию, Claude через Нидерланды, банк напрямую, и всё в одном подключении. Подойдут серверы любого списка: нажмите на сервис и выберите страну.',
      links: [['Как настроить', '/guide/services/'], ['Провайдерам: свои группы', '/providers/groups/']],
      card: 'Карточка «Сервисы по странам»: у каждого сервиса значок и страна',
      ways: 'Страны для YouTube и время ответа каждой',
    },
    gets: 'Что вы получаете',
    cards: [
      ['Input', 'Открывается любой список', 'Ссылка, QR-код или файл, в том числе сделанный для другого приложения.'],
      ['MeetingRoom', 'Прячется в видеозвонке', 'olcRTC ведёт туннель внутри звонка в сервисе встреч.'],
      ['Bolt', 'Умное подключение', 'Если протокол или сервер заблокирован, приложение берёт другой.'],
      ['SwapVert', 'Ваши правила', 'Сайты одной страны напрямую, только заблокированное через туннель или свой сервер для каждого вида сайтов.'],
      ['Shield', 'Блокировка без VPN', 'Не пускает трафик мимо, пока VPN не работает: Android, iPhone, Mac, Windows и Linux.'],
      ['Apps', 'Все протоколы в одном', 'VLESS Reality, XHTTP, WebTunnel, Hysteria2, TUIC, AnyTLS, Trojan, Shadowsocks, VMess, WireGuard, AmneziaWG, MASQUE и olcRTC.'],
    ],
    who: 'С чего начать',
    doors: [
      ['guide', 'Пользователям', 'Установить, добавить серверы, подключиться и что делать, если не работает.'],
      ['routers', 'Роутеры и серверы', 'Keenetic, ASUS, OpenWrt, MikroTik, сервер на Linux или Docker: одно подключение на весь дом.'],
      ['providers', 'Продавцам', 'Кнопка на вашей странице, что приложение читает из списка, лимиты.'],
      ['dev', 'Разработчикам', 'Как собрать приложение из исходного кода. Страницы на английском.'],
    ],
    speed: {
      head: 'Замеры',
      lists: (m) => `МБ памяти со списком из ${number(m.sites, 'ru')} миллиона сайтов`,
      open: (m) => `МБ памяти при ${m.connections} открытых соединениях`,
      lead: 'быстрее одна загрузка, чем у лучшего из трёх других движков',
      middle: (n) => `середина по ${n} ${n % 10 === 1 && n % 100 !== 11 ? 'протоколу' : 'протоколам'}`,
      best: (engine, value) => `лучший из других движков: ${value}, ${engine}`,
      where: (v) => `Ghostlane ${v}, его движок на Linux.`,
      more: 'Все замеры',
    },
    faq: 'Вопросы и ответы',
    questions: [
      ['Где взять серверы?', 'У провайдера. Своих серверов у приложения нет.', '/guide/add-servers/', 'Добавить серверы'],
      ['Можно поставить на роутер?', 'Да: Keenetic, ASUS с прошивкой Merlin, OpenWrt и MikroTik. Тогда через VPN работает весь дом.', '/routers/start/', 'Ghostlane на роутере'],
      ['Нужно ли платить?', 'Приложение бесплатное, с открытым кодом, покупать в нём нечего. Берёт ли деньги провайдер, это между вами и ним.', '/guide/features/', 'Что умеет приложение'],
      ['Подойдёт ли список для другого приложения?', 'Обычно да. Приложение читает ссылки и целые конфиги Xray, sing-box (JSON) и Clash (YAML): по адресу, вставленным текстом или файлом.', '/guide/add-servers/#что-может-быть-в-списке', 'Что может быть в списке'],
      ['Подключено, но ничего не открывается?', 'Попробуйте другой сервер или протокол, обновите список и проверьте маршрутизацию.', '/guide/troubleshooting/', 'Если не работает'],
      ['Что приложение собирает?', 'Аккаунта и аналитики нет.', '/guide/privacy/', 'Конфиденциальность'],
      ['Как удалить?', 'Как любое приложение. На Mac и Linux сначала выключите блокировку без VPN.', '/guide/troubleshooting/#как-удалить', 'Как удалить'],
    ],
    downloads: 'Скачать',
    systems: [
      ['iPhone и iPad', [['App Store', 'https://apps.apple.com/app/id6795355210']]],
      ['Android и Android TV', [['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app'], ['APK', `${FILE}Ghostlane-universal.apk`]]],
      ['Mac', [['Процессоры Apple', `${FILE}Ghostlane-mac-arm64.dmg`], ['Intel', `${FILE}Ghostlane-mac-x64.dmg`]]],
      ['Windows', [['Установщик', `${FILE}Ghostlane-win-x64.exe`]]],
      ['Linux', [['AppImage', `${FILE}Ghostlane-linux-x64.AppImage`]]],
      ['Роутеры и командная строка', [['Как установить', '/routers/start/'], ['Все файлы', RELEASES]]],
    ],
    news: (v) => `Новое в ${v}`,
    all: 'Все версии',
  },
  fa: {
    title: 'Ghostlane: برنامهٔ VPN متن‌باز',
    kicker: 'VPN متن‌باز',
    lead: 'یک برنامهٔ VPN رایگان برای سرورهایی که ارائه‌دهنده‌تان می‌دهد، روی گوشی، رایانه، تلویزیون و روتر.',
    download: 'دانلود',
    add: 'افزودن سرورها',
    phone: 'برنامه به سروری در آلمان وصل است و پایین آن فهرست کشورهاست',
    story: {
      head: 'برای هر سرویس یک کشور',
      text: 'یوتیوب از فنلاند، Claude از هلند، بانک مستقیم، همه در یک اتصال. سرورهای هر فهرستی به کار می‌آیند: سرویس را بزنید و کشورش را انتخاب کنید.',
      links: [['راه تنظیم', '/guide/services/'], ['برای ارائه‌دهندگان: گروه‌های خودتان', '/providers/groups/']],
      card: 'کارت «سرویس‌ها بر اساس کشور»: هر سرویس با نشان و کشورش',
      ways: 'کشورها برای یوتیوب با زمان پاسخ هر کدام',
    },
    gets: 'چه به دست می‌آورید',
    cards: [
      ['Input', 'هر فهرستی باز می‌شود', 'پیوند، کد QR یا فایل، حتی آنچه برای برنامهٔ دیگری ساخته شده.'],
      ['MeetingRoom', 'داخل یک تماس تصویری پنهان می‌شود', 'olcRTC تونل را داخل تماسی در یک سرویس جلسه می‌برد.'],
      ['Bolt', 'اتصال هوشمند', 'وقتی پروتکل یا سروری مسدود است، برنامه دیگری را برمی‌دارد.'],
      ['SwapVert', 'قوانین خودتان', 'سایت‌های یک کشور مستقیم، فقط سایت‌های مسدود از تونل، یا برای هر نوع سایت یک سرور.'],
      ['Shield', 'قطع اینترنت بدون VPN', 'وقتی VPN قطع است جلوی ترافیک را می‌گیرد، در اندروید، آیفون، مک، ویندوز و لینوکس.'],
      ['Apps', 'همهٔ پروتکل‌ها در یک برنامه', 'VLESS Reality، XHTTP، WebTunnel، Hysteria2، TUIC، AnyTLS، Trojan، Shadowsocks، VMess، WireGuard، AmneziaWG، MASQUE و olcRTC.'],
    ],
    who: 'از اینجا شروع کنید',
    doors: [
      ['guide', 'کاربران', 'نصب، افزودن سرورها، اتصال و این‌که اگر کار نکرد چه کنید.'],
      ['routers', 'روترها و سرورها', 'Keenetic، ‏ASUS، ‏OpenWrt، ‏MikroTik، سرور لینوکس یا Docker: یک اتصال برای همهٔ خانه. صفحه‌ها انگلیسی‌اند.'],
      ['providers', 'ارائه‌دهندگان', 'دکمهٔ صفحهٔ شما، آنچه برنامه از فهرست می‌خواند و محدودیت‌ها. صفحه‌ها انگلیسی‌اند.'],
      ['dev', 'توسعه‌دهندگان', 'ساختن برنامه از کد منبع. صفحه‌ها انگلیسی‌اند.'],
    ],
    speed: {
      head: 'اندازه‌گیری‌ها',
      lists: (m) => `مگابایت حافظه با فهرست ${m.sites} میلیون سایت`,
      open: (m) => `مگابایت حافظه با ${m.connections} اتصال باز`,
      lead: 'سریع‌تر در یک دانلود، نسبت به بهترینِ سه موتور دیگر',
      middle: (n) => `میانهٔ ${n} پروتکل`,
      best: (engine, value) => `بهترین موتور دیگر: ${value}، ‏${engine}`,
      where: (v) => `Ghostlane ${v}، موتور آن روی Linux.`,
      more: 'همهٔ بنچمارک‌ها',
    },
    faq: 'پرسش و پاسخ',
    questions: [
      ['سرور را از کجا بیاورم؟', 'از یک ارائه‌دهنده. برنامه سرور خودش را ندارد.', '/guide/add-servers/', 'افزودن سرورها'],
      ['می‌شود روی روتر نصبش کرد؟', 'بله: Keenetic، ‏ASUS با میان‌افزار Merlin، ‏OpenWrt و MikroTik. آن وقت همهٔ خانه از VPN استفاده می‌کند.', '/routers/start/', 'Ghostlane روی روتر'],
      ['باید پول بدهم؟', 'برنامه رایگان و متن‌باز است و چیزی برای خریدن ندارد. پول گرفتن یا نگرفتن ارائه‌دهنده بین شما و اوست.', '/guide/features/', 'برنامه چه می‌کند'],
      ['فهرستی که برای برنامهٔ دیگری است کار می‌کند؟', 'معمولاً بله. برنامه پیوندها و پیکربندی‌های کامل Xray، ‏sing-box ‏(JSON) و Clash ‏(YAML) را می‌خواند: با نشانی، متن چسبانده‌شده یا فایل.', '/guide/add-servers/#در-فهرست-چه-میتواند-باشد', 'در فهرست چه می‌تواند باشد'],
      ['وصل است ولی چیزی باز نمی‌شود؟', 'سرور یا پروتکل دیگر را امتحان کنید، فهرست را به‌روز کنید و مسیریابی را بررسی کنید.', '/guide/troubleshooting/', 'اگر کار نمی‌کند'],
      ['برنامه چه چیزی جمع می‌کند؟', 'حساب کاربری و آمارگیری ندارد.', '/guide/privacy/', 'حریم خصوصی'],
      ['چطور حذفش کنم؟', 'مثل هر برنامهٔ دیگر. در مک و لینوکس اول «قطع اینترنت بدون VPN» را خاموش کنید.', '/guide/troubleshooting/#چگونه-حذف-کنیم', 'چگونه حذف کنیم'],
    ],
    downloads: 'دانلود',
    systems: [
      ['آیفون و آیپد', [['App Store', 'https://apps.apple.com/app/id6795355210']]],
      ['اندروید و Android TV', [['Google Play', 'https://play.google.com/store/apps/details?id=org.proofkit.app'], ['APK', `${FILE}Ghostlane-universal.apk`]]],
      ['مک', [['پردازندهٔ Apple', `${FILE}Ghostlane-mac-arm64.dmg`], ['Intel', `${FILE}Ghostlane-mac-x64.dmg`]]],
      ['ویندوز', [['فایل نصب', `${FILE}Ghostlane-win-x64.exe`]]],
      ['لینوکس', [['AppImage', `${FILE}Ghostlane-linux-x64.AppImage`]]],
      ['روتر و خط فرمان', [['روش نصب', '/routers/start/'], ['همهٔ فایل‌ها', RELEASES]]],
    ],
    news: (v) => `تازه‌های ${v}`,
    all: 'همهٔ نسخه‌ها',
  },
};

// The place in `systems` of the visitor's own system, or null. Android first:
// its browsers also say "Linux".
function ownSystem(agent, touches) {
  if (/iPhone|iPad|iPod/.test(agent) || (/Macintosh/.test(agent) && touches > 1)) return 0;
  if (/Android/.test(agent)) return 1;
  if (/Macintosh/.test(agent)) return 2;
  if (/Windows/.test(agent)) return 3;
  if (/Linux|X11/.test(agent)) return 4;
  return null;
}

export default function Home() {
  const [own, setOwn] = useState(null);
  useEffect(() => setOwn(ownSystem(navigator.userAgent, navigator.maxTouchPoints)), []);
  const { i18n: { currentLocale } } = useDocusaurusContext();
  const words = WORDS[currentLocale] ?? WORDS.en;
  const news = site.news[currentLocale];
  const phone = {
    dark: useBaseUrl(`/img/phone-dark-${currentLocale}.webp`),
    light: useBaseUrl(`/img/phone-light-${currentLocale}.webp`),
  };
  const window_ = {
    dark: useBaseUrl(`/img/window-dark-${currentLocale}.webp`),
    light: useBaseUrl(`/img/window-light-${currentLocale}.webp`),
  };
  const story = ['services', 'services-country'].map((screen) => ({
    dark: useBaseUrl(`/img/${screen}-dark-${currentLocale}.webp`),
    light: useBaseUrl(`/img/${screen}-light-${currentLocale}.webp`),
  }));
  const icon = useBaseUrl('/img/icon.png');
  const systems = own === null ? words.systems : [words.systems[own], ...words.systems.filter((_, i) => i !== own)];
  // For search engines: only what stands on this page.
  const structured = [
    {
      '@context': 'https://schema.org',
      '@type': 'SoftwareApplication',
      name: 'Ghostlane',
      description: words.lead,
      applicationCategory: 'UtilitiesApplication',
      operatingSystem: 'iOS, iPadOS, Android, macOS, Windows, Linux',
      offers: { '@type': 'Offer', price: '0', priceCurrency: 'USD' },
    },
    {
      '@context': 'https://schema.org',
      '@type': 'FAQPage',
      mainEntity: words.questions.map(([question, answer]) => ({
        '@type': 'Question', name: question, acceptedAnswer: { '@type': 'Answer', text: answer },
      })),
    },
  ];
  return (
    <Layout title={words.title} description={words.lead} wrapperClassName="gl-home">
      <Head>
        {structured.map((data) => (
          <script key={data['@type']} type="application/ld+json">{JSON.stringify(data)}</script>
        ))}
      </Head>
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
          <div className="gl-devices">
            <div className="gl-window">
              <ThemedImage sources={window_} alt="" width="1000" height="1000" />
            </div>
            <div className="gl-phone">
              <ThemedImage sources={phone} alt={words.phone} width="600" height="1301" />
            </div>
          </div>
        </section>

        <section className="container gl-story">
          <div>
            <h2>{words.story.head}</h2>
            <p className="gl-lead">{words.story.text}</p>
            <p className="gl-actions">
              {words.story.links.map(([label, to]) => <Link key={to} className="gl-button" to={to}>{label}</Link>)}
            </p>
          </div>
          <div className="gl-pair">
            {story.map((sources, i) => (
              <div key={sources.dark}>
                <ThemedImage sources={sources} alt={i ? words.story.ways : words.story.card} width="600" height="1301" loading="lazy" />
              </div>
            ))}
          </div>
        </section>

        {site.links.benchmarks && site.speed && (
          <section className="container">
            <h2 className="gl-label">{words.speed.head}</h2>
            <ul className="gl-speed">
              {Object.entries(site.speed.figures).filter(([, figure]) => figure).map(([name, figure]) => (
                <li key={name}>
                  <strong dir="ltr">{number(figure.ours, currentLocale)}</strong>
                  <p>{words.speed[name](site.speed.method)}</p>
                  <p>{words.speed.best(TITLES[figure.engine], number(figure.best, currentLocale))}</p>
                </li>
              ))}
              {site.speed.lead && (
                <li>
                  <strong dir="ltr">{times(site.speed.lead.down, currentLocale)}</strong>
                  <p>{words.speed.lead}</p>
                  <p>{words.speed.middle(site.speed.lead.protocols)}</p>
                </li>
              )}
            </ul>
            <p>{words.speed.where(site.speed.version)} <Link to={site.links.benchmarks}>{words.speed.more}</Link></p>
          </section>
        )}

        <section className="container">
          <h2 className="gl-label">{words.gets}</h2>
          <ul className="gl-cards gl-cards--three">
            {words.cards.map(([name, title, text]) => (
              <li key={name} className="gl-card">
                <svg className="gl-icon" viewBox="0 0 24 24" width="28" height="28" aria-hidden="true" focusable="false">
                  <path d={ICONS[name]} fill="currentColor" />
                </svg>
                <h3>{title}</h3>
                <p>{text}</p>
              </li>
            ))}
          </ul>
        </section>

        <section className="container">
          <h2 className="gl-label">{words.who}</h2>
          <ul className="gl-cards gl-cards--two">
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
            {systems.map(([name, files]) => (
              <li key={name} className="gl-card">
                <h3>{name}</h3>
                <p className="gl-files">
                  {files.map(([label, href]) => (href.startsWith('/')
                    ? <Link key={href} to={href}>{label}</Link>
                    : <a key={href} href={href}>{label}</a>))}
                </p>
              </li>
            ))}
          </ul>
        </section>

        {news && (
          <section className="container">
            <h2 className="gl-label">{words.news(news.version)}</h2>
            <div className="gl-card">
              <ul className="gl-news" {...(news.english ? { lang: 'en', dir: 'ltr' } : {})}>
                {news.points.map((point) => <li key={point}>{point}</li>)}
              </ul>
              <p className="gl-files"><Link to={site.links['whats-new']}>{words.all}</Link></p>
            </div>
          </section>
        )}

        <section className="container gl-faq">
          <h2 className="gl-label">{words.faq}</h2>
          {words.questions.map(([question, answer, to, label]) => (
            <details key={question} className="gl-question">
              <summary>{question}</summary>
              <p>{answer} <Link to={to}>{label}</Link></p>
            </details>
          ))}
        </section>
      </main>
    </Layout>
  );
}
