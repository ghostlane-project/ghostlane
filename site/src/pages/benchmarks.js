// The measurements of the releases: /benchmarks/, /ru/benchmarks/ and
// /fa/benchmarks/. Every number comes from data/speed.json (scripts/speed.mjs),
// the points of the charts from static/benchmarks/data. Without scripts the
// headline, the figures, the bars and the map are on the page.
import React, { useEffect, useState } from 'react';
import Layout from '@theme/Layout';
import Link from '@docusaurus/Link';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import speed from '../data/speed.json';
import { FOUR, LEVEL, NUMBERS, PROTOCOLS, STEP, STEP_LATER, TITLES, number, times, upTo } from '../speed-shared.mjs';
import { HistoryChart, HoursChart, Legend, LoadChart, ProtocolCharts, RatioChart } from '../components/SpeedCharts';

const REPO = 'https://github.com/ghostlane-project/ghostlane';

// What these measurements do not show. A point goes on the day it is measured: with the table that has the number of `until`.
const NOT_SHOWN = [
  {
    id: 'apps',
    en: 'Engines are compared, not whole apps: no interface and no system VPN of a phone is in the numbers.',
    ru: 'Сравниваются движки, а не приложения целиком: интерфейса и системного VPN телефона в цифрах нет.',
    fa: 'موتورها مقایسه می‌شوند، نه برنامه‌ها: رابط کاربری و VPN سیستمی گوشی در این اعداد نیست.',
  },
  {
    id: 'systems',
    en: 'The builds are for Linux on x86-64, measured on GitHub’s machines.',
    ru: 'Сборки для Linux x86-64, замеры на машинах GitHub.',
    fa: 'نسخه‌ها برای Linux x86-64 ساخته شده‌اند و روی ماشین‌های GitHub اندازه‌گیری می‌شوند.',
  },
  {
    id: 'threads',
    en: 'An engine has one processor thread, so how well it uses many at once is not measured.',
    ru: 'У движка один поток процессора, поэтому работа сразу на многих потоках не измеряется.',
    fa: 'هر موتور یک رشتهٔ پردازنده دارد، پس استفادهٔ هم‌زمان از چند رشته اندازه‌گیری نمی‌شود.',
  },
  {
    id: 'cable',
    until: 'far',
    en: 'The cable between engine and server has no delay and no loss, as no real line does.',
    ru: 'Кабель между движком и сервером без задержки и потерь, каких на настоящей линии не бывает.',
    fa: 'کابل میان موتور و سرور تأخیر و اتلاف ندارد و هیچ خط واقعی‌ای این‌طور نیست.',
  },
  {
    id: 'packets',
    until: 'call',
    en: 'Small packets of calls and games are not measured.',
    ru: 'Мелкие пакеты звонков и игр не измеряются.',
    fa: 'بسته‌های کوچک تماس‌ها و بازی‌ها اندازه‌گیری نمی‌شوند.',
  },
  {
    id: 'opening',
    until: 'open_cpu',
    en: 'How many new connections a second an engine opens is not measured.',
    ru: 'Сколько новых соединений в секунду открывает движок, не измеряется.',
    fa: 'این‌که موتور در هر ثانیه چند اتصال تازه باز می‌کند اندازه‌گیری نمی‌شود.',
  },
  {
    id: 'hours',
    en: 'A run of many hours is not measured.',
    ru: 'Работа в течение многих часов не измеряется.',
    fa: 'کارکرد چندساعته اندازه‌گیری نمی‌شود.',
  },
  {
    id: 'battery',
    en: 'How many hours of battery that is.',
    ru: 'Сколько это часов батареи.',
    fa: 'این‌که این چند ساعت باتری می‌شود.',
  },
];

const plural = (n, one, many) => (n % 10 === 1 && n % 100 !== 11 ? one : many);
const hoursRu = (n) => (n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14) ? 'часа' : plural(n, 'час', 'часов'));

const WORDS = {
  en: {
    title: 'Benchmarks: Ghostlane beside other engines',
    description: 'Open measurements of memory, memory under load and speed of the Ghostlane engine beside sing-box, Xray-core and mihomo, with the scripts to repeat them.',
    kicker: 'Benchmarks',
    comma: ', ',
    headline: (c, from) => `In ${from}: ahead in ${c.ahead} comparisons of ${c.total}, level in ${c.level}, behind in ${c.behind || 'none'}`,
    from: { series: (v) => `the long measurement of ${v}`, table: (v) => `the release table of ${v}` },
    tableToo: (v, n) => `The release’s own table for ${v} has cells where another engine is ahead: ${n}.`,
    seeThem: 'See them',
    lead: 'An engine is the part of an app that carries the traffic. These are open measurements, and each of them can be repeated.',
    repeatLink: 'How to repeat them',
    measured: (v, e) => `Ghostlane ${v} beside ${e}.`,
    middle: (n) => `The middle of ${n} protocols, beside the best of the three others.`,
    leads: { mem: 'less memory under load', open: (n) => `less memory with ${n} connections open`, down: 'faster in one download', page: 'faster to open a page beside eight downloads' },
    before: (v) => `Ghostlane ${v}`,
    memory: 'Memory: large lists of sites',
    memoryLead: (sites) => `A VPN app can be given lists of sites that go past the tunnel. A list of ${sites} million sites is the largest in the public routing lists many people load.`,
    starting: 'While the list loads, MB',
    rest: 'With the list loaded, MB',
    limit: (mb) => `${mb} MB: about as much as iOS leaves a VPN’s tunnel before it ends it`,
    notPhone: 'Measured on Linux with the same list for every engine, not on an iPhone.',
    load: 'Memory under load',
    whole: 'Memory over the whole run',
    loadLead: 'Memory over the whole run: rest, one download, one upload, eight downloads at once, rest again.',
    open: (n) => `Memory while ${n} connections are open`,
    peakOver: (name) => `Highest point over the load, ${name}`,
    peakOpen: (n) => `Highest point with ${n} connections`,
    protocol: 'Protocol',
    hoursTitle: (n) => `${n === 5 ? 'Five' : n} hours in a row`,
    hoursMinute: (n, line, m) => `Each engine ran for ${n} hours on a machine of its own, over ${line}, the same minute again and again: ${m.pages} pages one after another, eight downloads for ${m.down} s and an upload for ${m.up} s, ${m.opened} new connections that open, stay and go, then silence, as a phone is used and put away.`,
    hoursHeld: (n, every, [from, to], others) => `At the end of the silence Ghostlane held ${from} MB after the first ${every} minutes and ${to} MB after ${n} hours; over the same time ${others}.`,
    hoursOther: (name, from, to) => `${name} went from ${from} to ${to} MB`,
    hoursSettled: 'No engine’s memory grows without end: by the last hour each holds about what it held halfway.',
    hoursGrowing: (names) => `Memory was still growing in the last hour: ${names}.`,
    hoursChart: 'Memory at the end of each minute’s silence',
    speed: 'Speed, and what it is for',
    one: 'One download, Gbit/s',
    eight: 'Eight downloads at once, Gbit/s',
    page: (kb) => `A ${kb} KB page beside them, ms`,
    speedLead: 'Nobody has such a line at home. What such a number says is how little the engine works for each byte.',
    speedWhy: 'The less an engine works, the less it takes from a battery. A phone stays cool, a small router keeps up with the line, and a page opens at once while something downloads.',
    cpu: 'Processor time for 1 GB down, seconds (less is better)',
    wait: (kb) => `Wait for a ${kb} KB page beside eight downloads, ms (less is better)`,
    further: 'A server far away, a call, many connections',
    furtherLead: (m) => `This server is ${m.away} ms away, there and back, over a line of ${m.line} Mbit/s that loses one packet of ${m.loses}. The call runs beside eight downloads, without that line.`,
    less: 'less is better',
    more: 'more is better',
    every: 'Every protocol beside the other engines',
    everyLead: 'How many times better Ghostlane is than the best of the other three in each number. A number in a cell opens its charts. ▼ marks where another is ahead.',
    everyFar: (rate) => `The line to the far server carries ${rate} Mbit/s and loses packets. No engine is faster than the line, so ×1 is what to expect there.`,
    everyOwn: 'How a release compares with the one before it stands below:',
    mapCaption: (v) => `Map of protocols and numbers, Ghostlane ${v}`,
    ahead: 'ahead',
    level: 'level',
    behind: 'behind',
    against: (name) => `against ${name}`,
    numbers: {
      down: 'One download', up: 'Upload', many: 'Eight downloads', page: 'Page beside', start: 'Start',
      down_cpu: 'Processor: down', up_cpu: 'Processor: up', many_cpu: 'Processor: eight', mem: 'Memory under load', open: 'Memory, {n} connections', many_wait: 'Longest pause',
      call: 'Call beside', far_page: 'Far page', far: 'Far download', far_cpu: 'Processor: far download', open_cpu: 'Processor: new connections',
    },
    groups: { speed: 'Speed', beside: 'Beside eight downloads', far: 'Far server', cpu: 'Processor time', memory: 'Memory', start: 'Start' },
    short: {
      many: 'eight down', down: 'one down', up: 'upload', page: 'page', call: 'call', many_wait: 'longest pause', far_page: 'page', far: 'down',
      many_cpu: 'eight down', down_cpu: 'one down', up_cpu: 'upload', far_cpu: 'far', open_cpu: 'new ones', mem: 'under load', open: '{n} open', start: 'first byte',
    },
    long: {
      down: 'One download, Gbit/s', up: 'Upload, Gbit/s', many: 'Eight downloads at once, Gbit/s', page: 'A page beside eight downloads, ms', start: 'Start to the first byte, ms',
      down_cpu: 'Processor time for 1 GB down, seconds', up_cpu: 'Processor time for 1 GB up, seconds', many_cpu: 'Processor time for 1 GB in eight downloads, seconds',
      call: 'A call’s packet there and back beside eight downloads, ms (99 of 100 are faster)', far_page: 'A page from the far server, ms', far: 'One download from the far server, Mbit/s', far_cpu: 'Processor time for 1 GB from the far server, at the speed of a home line, seconds', open_cpu: 'Processor time for 1,000 new connections, seconds',
      rest: 'Memory at rest, MB', mem: 'Memory with eight downloads, MB', open: 'Memory with {n} connections open, MB', starting: 'Memory while it starts, MB', many_wait: 'Longest pause of eight downloads, ms',
      listsMem: 'Memory with the large list loaded, MB', listsStart: 'Start to the first byte with that list, ms', listsStarting: 'Memory while that list loads, MB',
    },
    notes: { vpn: 'VPN mode', plain: 'not HTTPS inside', relay: 'through a TURN relay', olcrtc: 'inside a video call', lists: 'with the large list' },
    charts: 'Charts over time',
    chartsLead: 'Every engine twice for each protocol. Point at a chart, or focus it and use the arrow keys.',
    engines: 'Engines',
    loading: 'Loading the points…',
    failed: 'The points did not load. Reload the page.',
    units: { middle: 'Middle', most: 'Highest', s: 's', h: 'h', min: 'min', start: 'start', gbit: 'Gbit/s', ms: 'ms', mb: 'MB', cpu: 's for 1 GB' },
    progress: 'What changed in Ghostlane itself',
    progressLead: 'Each release is measured beside the one before it, on the same machine in the same run. What differs between them is our own work, for better or for worse.',
    progressMiddle: (v, n) => `Since ${v}: the middle of ${n} protocols.`,
    progressHow: 'A difference counts when at least nine pairs of tries out of ten show it. Above the middle line a number is better than in the first release measured. Versions that are missing here did not come out for every system.',
    progressAll: 'All protocols, the middle one',
    listsStep: { start: 'Start with the large list, ms', starting: 'Memory while the large list loads, MB', mem: 'Memory with the large list, MB' },
    progressLeads: { down_cpu: 'less processor time for a download', many: 'faster in eight downloads at once' },
    since: (v) => `since ${v}`,
    step: (v, before, c) => `${v} after ${before}: better ${c.better}, the same ${c.same}, worse ${c.worse}`,
    stepCaption: (v) => `What ${v} changed, by protocol and number`,
    history: 'Version by version, beside the best other engine',
    historyLead: 'Each release beside the best other engine of the same run, since the machines differ from run to run. Above the middle line Ghostlane is ahead. The tip has the numbers themselves.',
    historyBreak: (v) => `Up to ${v} the server stood on the same network as the engine, so do not hold a number of then against one of now.`,
    level1: 'level',
    historyOf: (name, what) => `${name}, ${what}, by release`,
    largeList: 'Memory with the large list',
    others: 'Where others are ahead',
    none: 'Nobody was ahead in this measurement.',
    otherLine: (line, what, engine, theirs, ours, v) => `${line}. ${what}: ${engine} ${theirs}, Ghostlane ${ours} (measured for ${v}).`,
    all: (v) => `Every number of the release’s table, ${v}`,
    allLead: 'Every number of the table is here, those where another engine is ahead too. No row is hidden.',
    not: 'What this does not show',
    notEnd: 'What is missing here comes into the measurement whoever it favours. What would be unfair to another engine is a mistake to report:',
    issues: 'open an issue',
    how: 'How it is measured',
    howPoints: (tries) => [
      'On GitHub’s machines, the source every Ghostlane app is built from and the other engines’ own releases for Linux.',
      'One program runs at a time and has one processor thread.',
      'The server is the protocol’s own one, or that of the engine most people serve it with. It stands in a network of its own on the same machine, as on another computer with a cable between.',
      'What is carried is TLS 1.3, as nearly all of a person’s traffic is.',
      `A number of the table is the middle one of ${tries} tries.`,
      'Memory is what the engine itself holds.',
    ],
    setup: 'How the others are set up',
    setupText: 'Every engine gets the settings its own documentation gives, with nothing tuned.',
    linesFile: 'The settings of every engine',
    enginesFile: 'Their versions and sums',
    repeat: 'Repeat it yourself',
    repeatText: 'On a Linux computer with nothing else to do:',
    noComputer: 'Without a computer: fork the repository, open Actions, choose Speed and press Run workflow. It is the same workflow, on the same kind of machine, that measures the releases.',
    docs: 'How it is measured, in full',
    run: 'The run these numbers are from',
    files: 'The files themselves',
  },
  ru: {
    title: 'Бенчмарки: Ghostlane рядом с другими движками',
    description: 'Открытые замеры памяти, памяти под нагрузкой и скорости движка Ghostlane рядом с sing-box, Xray-core и mihomo, со скриптами, чтобы повторить.',
    kicker: 'Бенчмарки',
    comma: ', ',
    headline: (c, from) => `${from}: впереди в ${c.ahead} ${plural(c.ahead, 'сравнении', 'сравнениях')} из ${c.total}, наравне в ${c.level}, позади ${c.behind ? `в ${c.behind}` : 'ни в одном'}`,
    from: { series: (v) => `В долгом замере ${v}`, table: (v) => `В таблице выпуска ${v}` },
    tableToo: (v, n) => `В собственной таблице выпуска ${v} есть клетки, где впереди другой движок: ${n}.`,
    seeThem: 'Посмотреть их',
    lead: 'Движок это часть приложения, которая несёт трафик. Замеры открыты, каждый можно повторить.',
    repeatLink: 'Как повторить',
    measured: (v, e) => `Ghostlane ${v} рядом с ${e}.`,
    middle: (n) => `Середина по ${n} ${plural(n, 'протоколу', 'протоколам')}, рядом с лучшим из трёх других.`,
    leads: { mem: 'меньше памяти под нагрузкой', open: (n) => `меньше памяти при ${n} соединениях`, down: 'быстрее одна загрузка', page: 'быстрее открывается страница рядом с восемью загрузками' },
    before: (v) => `Ghostlane ${v}`,
    memory: 'Память: большие списки сайтов',
    memoryLead: (sites) => `VPN-приложению можно дать списки сайтов, которые идут мимо туннеля. Список из ${sites} миллиона сайтов самый большой в открытых списках маршрутизации, которые грузят многие.`,
    starting: 'Пока список загружается, МБ',
    rest: 'Со загруженным списком, МБ',
    limit: (mb) => `${mb} МБ: примерно столько iOS оставляет туннелю VPN, прежде чем завершить его`,
    notPhone: 'Измерено на Linux с одним и тем же списком для всех движков, не на iPhone.',
    load: 'Память под нагрузкой',
    whole: 'Память за весь прогон',
    loadLead: 'Память за весь прогон: покой, одна загрузка, отправка, восемь загрузок сразу, снова покой.',
    open: (n) => `Память, пока открыты ${n} соединений`,
    peakOver: (name) => `Самая высокая точка под нагрузкой, ${name}`,
    peakOpen: (n) => `Самая высокая точка при ${n} соединениях`,
    protocol: 'Протокол',
    hoursTitle: (n) => `${n === 5 ? 'Пять' : n} ${hoursRu(n)} подряд`,
    hoursMinute: (n, line, m) => `Каждый движок отработал ${n} ${hoursRu(n)} подряд на своей машине по ${line}. Одна и та же минута повторялась снова и снова: страницы одна за другой (${m.pages}), восемь загрузок ${m.down} с и отправка ${m.up} с, новые соединения (${m.opened}), которые открываются, держатся и закрываются, потом тишина, как когда телефоном попользовались и отложили.`,
    hoursHeld: (n, every, [from, to], others) => `В конце тишины Ghostlane занимала ${from} МБ после первых ${every} минут и ${to} МБ после ${n} ${plural(n, 'часа', 'часов')}; за то же время ${others}.`,
    hoursOther: (name, from, to) => `у ${name} было ${from}, стало ${to} МБ`,
    hoursSettled: 'Ни у одного движка память не растёт без конца: в последний час каждый занимает примерно столько же, сколько в середине прогона.',
    hoursGrowing: (names) => `В последний час память ещё росла: ${names}.`,
    hoursChart: 'Память в конце тишины каждой минуты',
    speed: 'Скорость и зачем она',
    one: 'Одна загрузка, Гбит/с',
    eight: 'Восемь загрузок сразу, Гбит/с',
    page: (kb) => `Страница в ${kb} КБ рядом с ними, мс`,
    speedLead: 'Такой линии дома нет ни у кого. Такое число говорит о том, как мало движок работает на каждый байт.',
    speedWhy: 'Чем меньше движок работает, тем меньше он берёт от батареи. Телефон не греется, маленький роутер успевает за линией, а страница открывается сразу, пока что-то качается.',
    cpu: 'Время процессора на 1 ГБ загрузки, секунды (меньше лучше)',
    wait: (kb) => `Ожидание страницы в ${kb} КБ рядом с восемью загрузками, мс (меньше лучше)`,
    further: 'Далёкий сервер, звонок, много соединений',
    furtherLead: (m) => `Этот сервер в ${m.away} мс, туда и обратно, и линия до него на ${m.line} Мбит/с теряет один пакет из ${m.loses}. Звонок идёт рядом с восемью загрузками, без этой линии.`,
    less: 'меньше лучше',
    more: 'больше лучше',
    every: 'Каждый протокол рядом с другими движками',
    everyLead: 'Во сколько раз Ghostlane лучше самого сильного из трёх других в каждой цифре. Число в клетке открывает графики. Знак ▼ там, где впереди другой.',
    everyFar: (rate) => `Линия до далёкого сервера даёт ${rate} Мбит/с и теряет пакеты. Быстрее самой линии не может ни один движок, поэтому ×1 там обычное дело.`,
    everyOwn: 'Сравнение выпуска с предыдущим стоит ниже:',
    mapCaption: (v) => `Карта протоколов и цифр, Ghostlane ${v}`,
    ahead: 'впереди',
    level: 'наравне',
    behind: 'позади',
    against: (name) => `против ${name}`,
    numbers: {
      down: 'Одна загрузка', up: 'Отправка', many: 'Восемь загрузок', page: 'Страница', start: 'Запуск',
      down_cpu: 'Процессор: загрузка', up_cpu: 'Процессор: отправка', many_cpu: 'Процессор: восемь', mem: 'Память под нагрузкой', open: 'Память, {n} соединений', many_wait: 'Самая долгая пауза',
      call: 'Звонок', far_page: 'Страница издалека', far: 'Загрузка издалека', far_cpu: 'Процессор: загрузка издалека', open_cpu: 'Процессор: новые соединения',
    },
    groups: { speed: 'Скорость', beside: 'Рядом с восемью загрузками', far: 'Далёкий сервер', cpu: 'Время процессора', memory: 'Память', start: 'Запуск' },
    short: {
      many: 'восемь загрузок', down: 'одна загрузка', up: 'отправка', page: 'страница', call: 'звонок', many_wait: 'пауза', far_page: 'страница', far: 'загрузка',
      many_cpu: 'восемь загрузок', down_cpu: 'одна загрузка', up_cpu: 'отправка', far_cpu: 'издалека', open_cpu: 'новые соедин.', mem: 'под нагрузкой', open: '{n} соедин.', start: 'первый байт',
    },
    long: {
      down: 'Одна загрузка, Гбит/с', up: 'Отправка, Гбит/с', many: 'Восемь загрузок сразу, Гбит/с', page: 'Страница рядом с восемью загрузками, мс', start: 'От запуска до первого байта, мс',
      down_cpu: 'Процессор на 1 ГБ загрузки, секунды', up_cpu: 'Процессор на 1 ГБ отправки, секунды', many_cpu: 'Процессор на 1 ГБ в восьми загрузках, секунды',
      call: 'Пакет звонка туда и обратно рядом с восемью загрузками, мс (99 из 100 быстрее)', far_page: 'Страница с далёкого сервера, мс', far: 'Одна загрузка с далёкого сервера, Мбит/с', far_cpu: 'Процессор на 1 ГБ с далёкого сервера, на скорости домашней линии, секунды', open_cpu: 'Процессор на 1000 новых соединений, секунды',
      rest: 'Память в покое, МБ', mem: 'Память при восьми загрузках, МБ', open: 'Память при {n} соединениях, МБ', starting: 'Память при запуске, МБ', many_wait: 'Самая долгая пауза восьми загрузок, мс',
      listsMem: 'Память с большим списком, МБ', listsStart: 'От запуска до первого байта с этим списком, мс', listsStarting: 'Память, пока этот список загружается, МБ',
    },
    notes: { vpn: 'VPN-режим', plain: 'внутри не HTTPS', relay: 'через реле TURN', olcrtc: 'внутри видеозвонка', lists: 'с большим списком' },
    charts: 'Графики по времени',
    chartsLead: 'Каждый движок по два раза на каждом протоколе. Наведите на график или перейдите к нему клавишей Tab и двигайтесь стрелками.',
    engines: 'Движки',
    loading: 'Загружаю точки…',
    failed: 'Точки не загрузились. Обновите страницу.',
    units: { middle: 'Середина', most: 'Самое большое', s: 'с', h: 'ч', min: 'мин', start: 'запуск', gbit: 'Гбит/с', ms: 'мс', mb: 'МБ', cpu: 'с на 1 ГБ' },
    progress: 'Что менялось в самой Ghostlane',
    progressLead: 'Каждый выпуск измеряется рядом с предыдущим, на той же машине и в том же прогоне. Разница между ними это наша собственная работа, к лучшему или к худшему.',
    progressMiddle: (v, n) => `С версии ${v}: середина по ${n} протоколам.`,
    progressHow: 'Разница засчитывается, если её показали хотя бы девять пар попыток из десяти. Выше средней линии число лучше, чем в первом измеренном выпуске. Версий, которых здесь нет, для всех систем не было.',
    progressAll: 'Все протоколы, середина',
    listsStep: { start: 'Запуск с большим списком, мс', starting: 'Память, пока большой список загружается, МБ', mem: 'Память с большим списком, МБ' },
    progressLeads: { down_cpu: 'меньше времени процессора на загрузку', many: 'быстрее восемь загрузок сразу' },
    since: (v) => `с ${v}`,
    step: (v, before, c) => `${v} после ${before}: лучше ${c.better}, так же ${c.same}, хуже ${c.worse}`,
    stepCaption: (v) => `Что изменил выпуск ${v}, по протоколам и цифрам`,
    history: 'Версия за версией, рядом с самым сильным другим движком',
    historyLead: 'Каждый выпуск рядом с самым сильным другим движком того же прогона, потому что машины от прогона к прогону разные. Выше средней линии Ghostlane впереди. Сами числа в подсказке.',
    historyBreak: (v) => `До ${v} включительно сервер стоял в той же сети, что и движок, поэтому числа тех выпусков не сравнивайте с нынешними.`,
    level1: 'наравне',
    historyOf: (name, what) => `${name}, ${what}, по выпускам`,
    largeList: 'Память с большим списком',
    others: 'Где впереди другие',
    none: 'В этом замере впереди не был никто.',
    otherLine: (line, what, engine, theirs, ours, v) => `${line}. ${what}: ${engine} ${theirs}, Ghostlane ${ours} (замер для ${v}).`,
    all: (v) => `Все цифры таблицы выпуска ${v}`,
    allLead: 'Здесь каждая цифра таблицы, в том числе там, где впереди другой движок. Ни одна строка не скрыта.',
    not: 'Чего эти замеры не показывают',
    notEnd: 'Чего здесь не хватает, то войдёт в замеры, в чью бы пользу оно ни оказалось. Что несправедливо к другому движку, это ошибка, о которой стоит сообщить:',
    issues: 'создать issue',
    how: 'Как измеряется',
    howPoints: (tries) => [
      'На машинах GitHub: исходный код, из которого собирается каждое приложение Ghostlane, и выпуски других движков для Linux.',
      'Работает одна программа за раз, и у неё один поток процессора.',
      'Сервер свой у протокола или тот, с которым его чаще всего ставят. Он в отдельной сети на той же машине, как на другом компьютере через кабель.',
      'Несётся TLS 1.3, как почти весь трафик человека.',
      `Число в таблице это середина из ${tries} попыток.`,
      'Память это то, что держит сам движок.',
    ],
    setup: 'Как настроены другие',
    setupText: 'Каждый движок получает настройки из собственной документации, без подкручивания.',
    linesFile: 'Настройки каждого движка',
    enginesFile: 'Их версии и контрольные суммы',
    repeat: 'Повторите сами',
    repeatText: 'На компьютере с Linux, где больше ничего не работает:',
    noComputer: 'Без компьютера: сделайте fork репозитория, откройте Actions, выберите Speed и нажмите Run workflow. Это тот же workflow, на такой же машине, что измеряет выпуски.',
    docs: 'Как измеряется, полностью (на английском)',
    run: 'Прогон, из которого эти числа',
    files: 'Сами файлы',
  },
  fa: {
    title: 'بنچمارک‌ها: Ghostlane در کنار موتورهای دیگر',
    description: 'اندازه‌گیری‌های باز حافظه، حافظه زیر بار و سرعت موتور Ghostlane در کنار sing-box، ‏Xray-core و mihomo، همراه اسکریپت‌ها برای تکرار.',
    kicker: 'بنچمارک‌ها',
    comma: '، ',
    headline: (c, from) => `${from}: جلوتر در ${c.ahead} مقایسه از ${c.total}، برابر در ${c.level} مقایسه و ${c.behind ? `عقب‌تر در ${c.behind}` : 'در هیچ‌کدام عقب‌تر نیست'}`,
    from: { series: (v) => `در اندازه‌گیری طولانی ${v}`, table: (v) => `در جدول انتشار ${v}` },
    tableToo: (v, n) => `جدول خودِ انتشار ${v} خانه‌هایی دارد که موتور دیگری در آن‌ها جلوتر است: ${n}.`,
    seeThem: 'دیدن آن‌ها',
    lead: 'موتور بخشی از برنامه است که ترافیک را جابه‌جا می‌کند. این اندازه‌گیری‌ها باز هستند و می‌توانید هر کدام را خودتان تکرار کنید.',
    repeatLink: 'روش تکرار',
    measured: (v, e) => `Ghostlane ${v} در کنار ${e}.`,
    middle: (n) => `میانهٔ ${n} پروتکل، در کنار بهترینِ سه موتور دیگر.`,
    leads: { mem: 'حافظهٔ کمتر زیر بار', open: (n) => `حافظهٔ کمتر با ${n} اتصال باز`, down: 'سریع‌تر در یک دانلود', page: 'باز شدن سریع‌ترِ صفحه در کنار هشت دانلود' },
    before: (v) => `Ghostlane ${v}`,
    memory: 'حافظه: فهرست‌های بزرگ سایت',
    memoryLead: (sites) => `می‌شود به برنامهٔ VPN فهرست سایت‌هایی داد که از تونل رد نشوند. فهرست ${sites} میلیون سایت بزرگ‌ترین فهرست در مجموعه‌های مسیریابی عمومی است که بسیاری بارگذاری می‌کنند.`,
    starting: 'هنگام بارگذاری فهرست، مگابایت',
    rest: 'با فهرست بارگذاری‌شده، مگابایت',
    limit: (mb) => `${mb} مگابایت: تقریباً همان‌قدر که iOS به تونل VPN می‌دهد و پس از آن می‌بنددش`,
    notPhone: 'روی Linux و با همان یک فهرست برای همهٔ موتورها اندازه‌گیری شده، نه روی آیفون.',
    load: 'حافظه زیر بار',
    whole: 'حافظه در تمام اجرا',
    loadLead: 'حافظه در تمام اجرا: استراحت، یک دانلود، یک آپلود، هشت دانلود هم‌زمان و دوباره استراحت.',
    open: (n) => `حافظه وقتی ${n} اتصال باز است`,
    peakOver: (name) => `بالاترین نقطه زیر بار، ${name}`,
    peakOpen: (n) => `بالاترین نقطه با ${n} اتصال`,
    protocol: 'پروتکل',
    hoursTitle: (n) => `${n === 5 ? 'پنج' : n} ساعت پشت سر هم`,
    hoursMinute: (n, line, m) => `هر موتور ${n} ساعت روی ماشین خودش با ${line} کار کرد و همان یک دقیقه بارها تکرار شد: ${m.pages} صفحه پشت سر هم، هشت دانلود به مدت ${m.down} ثانیه و یک آپلود به مدت ${m.up} ثانیه، ${m.opened} اتصال تازه که باز می‌شوند، می‌مانند و بسته می‌شوند، و بعد سکوت، مثل گوشی‌ای که از آن استفاده می‌کنند و کنارش می‌گذارند.`,
    hoursHeld: (n, every, [from, to], others) => `در پایان سکوت، Ghostlane پس از ${every} دقیقهٔ اول ${from} مگابایت و پس از ${n} ساعت ${to} مگابایت حافظه داشت؛ در همین مدت ${others}.`,
    hoursOther: (name, from, to) => `${name} از ${from} به ${to} مگابایت رسید`,
    hoursSettled: 'حافظهٔ هیچ موتوری بی‌پایان رشد نمی‌کند: در ساعت آخر هر کدام تقریباً همان‌قدر نگه می‌دارد که در میانهٔ اجرا داشت.',
    hoursGrowing: (names) => `حافظه در ساعت آخر هنوز رو به افزایش بود: ${names}.`,
    hoursChart: 'حافظه در پایان سکوتِ هر دقیقه',
    speed: 'سرعت و فایدهٔ آن',
    one: 'یک دانلود، Gbit/s',
    eight: 'هشت دانلود هم‌زمان، Gbit/s',
    page: (kb) => `صفحهٔ ${kb} کیلوبایتی در کنار آن‌ها، ms`,
    speedLead: 'هیچ‌کس در خانه چنین خطی ندارد. چنین عددی نشان می‌دهد موتور برای هر بایت چقدر کم کار می‌کند.',
    speedWhy: 'هر چه موتور کمتر کار کند، کمتر از باتری می‌کشد. گوشی داغ نمی‌شود، روتر کوچک از پس خط برمی‌آید و وقتی چیزی دانلود می‌شود صفحه همان لحظه باز می‌شود.',
    cpu: 'زمان پردازنده برای دانلود 1 گیگابایت، ثانیه (کمتر بهتر)',
    wait: (kb) => `انتظار برای صفحهٔ ${kb} کیلوبایتی در کنار هشت دانلود، ms (کمتر بهتر)`,
    further: 'سرور دور، تماس و اتصال‌های زیاد',
    furtherLead: (m) => `این سرور رفت و برگشت ${m.away} میلی‌ثانیه فاصله دارد و خط ${m.line} Mbit/s تا آن از هر ${m.loses} بسته یکی را گم می‌کند. تماس در کنار هشت دانلود و بدون این خط است.`,
    less: 'کمتر بهتر است',
    more: 'بیشتر بهتر است',
    every: 'همهٔ پروتکل‌ها در کنار موتورهای دیگر',
    everyLead: 'Ghostlane در هر عدد چند برابر بهتر از قوی‌ترینِ سه موتور دیگر است. زدن روی عدد، نمودارهای آن را باز می‌کند. نشان ▼ یعنی دیگری جلوتر است.',
    everyFar: (rate) => `خط تا سرور دور ${rate} Mbit/s ظرفیت دارد و گاهی بسته گم می‌کند. هیچ موتوری از خودِ خط سریع‌تر نیست، پس ×1 در آنجا طبیعی است.`,
    everyOwn: 'مقایسهٔ هر انتشار با انتشار پیش از آن در پایین‌تر آمده است:',
    mapCaption: (v) => `نقشهٔ پروتکل‌ها و اعداد، Ghostlane ${v}`,
    ahead: 'جلوتر',
    level: 'برابر',
    behind: 'عقب‌تر',
    against: (name) => `در برابر ${name}`,
    numbers: {
      down: 'یک دانلود', up: 'آپلود', many: 'هشت دانلود', page: 'صفحه', start: 'راه‌اندازی',
      down_cpu: 'پردازنده: دانلود', up_cpu: 'پردازنده: آپلود', many_cpu: 'پردازنده: هشت‌تایی', mem: 'حافظه زیر بار', open: 'حافظه، {n} اتصال', many_wait: 'طولانی‌ترین مکث',
      call: 'تماس', far_page: 'صفحه از دور', far: 'دانلود از دور', far_cpu: 'پردازنده: دانلود از دور', open_cpu: 'پردازنده: اتصال‌های تازه',
    },
    groups: { speed: 'سرعت', beside: 'در کنار هشت دانلود', far: 'سرور دور', cpu: 'زمان پردازنده', memory: 'حافظه', start: 'راه‌اندازی' },
    short: {
      many: 'هشت دانلود', down: 'یک دانلود', up: 'آپلود', page: 'صفحه', call: 'تماس', many_wait: 'مکث', far_page: 'صفحه', far: 'دانلود',
      many_cpu: 'هشت دانلود', down_cpu: 'یک دانلود', up_cpu: 'آپلود', far_cpu: 'از دور', open_cpu: 'اتصال‌های تازه', mem: 'زیر بار', open: '{n} اتصال', start: 'نخستین بایت',
    },
    long: {
      down: 'یک دانلود، Gbit/s', up: 'آپلود، Gbit/s', many: 'هشت دانلود هم‌زمان، Gbit/s', page: 'صفحه در کنار هشت دانلود، ms', start: 'از راه‌اندازی تا نخستین بایت، ms',
      down_cpu: 'زمان پردازنده برای دانلود 1 گیگابایت، ثانیه', up_cpu: 'زمان پردازنده برای آپلود 1 گیگابایت، ثانیه', many_cpu: 'زمان پردازنده برای 1 گیگابایت در هشت دانلود، ثانیه',
      call: 'رفت و برگشت بستهٔ تماس در کنار هشت دانلود، ms (99 تا از 100 سریع‌ترند)', far_page: 'صفحه از سرور دور، ms', far: 'یک دانلود از سرور دور، Mbit/s', far_cpu: 'زمان پردازنده برای 1 GB از سرور دور، با سرعت خط خانگی، ثانیه', open_cpu: 'زمان پردازنده برای 1000 اتصال تازه، ثانیه',
      rest: 'حافظه در حالت استراحت، مگابایت', mem: 'حافظه با هشت دانلود، مگابایت', open: 'حافظه با {n} اتصال باز، مگابایت', starting: 'حافظه هنگام راه‌اندازی، مگابایت', many_wait: 'طولانی‌ترین مکث هشت دانلود، ms',
      listsMem: 'حافظه با فهرست بزرگ، مگابایت', listsStart: 'از راه‌اندازی تا نخستین بایت با آن فهرست، ms', listsStarting: 'حافظه هنگام بارگذاری آن فهرست، مگابایت',
    },
    notes: { vpn: 'حالت VPN', plain: 'بدون HTTPS در داخل', relay: 'از رلهٔ TURN', olcrtc: 'داخل تماس تصویری', lists: 'با فهرست بزرگ' },
    charts: 'نمودارها در طول زمان',
    chartsLead: 'هر موتور روی هر پروتکل دو بار اجرا می‌شود. نشانگر را روی نمودار ببرید یا با Tab به آن بروید و با کلیدهای جهت حرکت کنید.',
    engines: 'موتورها',
    loading: 'در حال دریافت نقطه‌ها…',
    failed: 'نقطه‌ها دریافت نشدند. صفحه را دوباره بارگذاری کنید.',
    units: { middle: 'میانه', most: 'بیشترین', s: 's', h: 'h', min: 'min', start: 'اجرای', gbit: 'Gbit/s', ms: 'ms', mb: 'MB', cpu: 's/GB' },
    progress: 'در خود Ghostlane چه تغییر کرد',
    progressLead: 'هر انتشار در کنار انتشار پیش از خود، روی همان ماشین و در همان اجرا اندازه‌گیری می‌شود. تفاوت آن‌ها کار خود ماست، چه بهتر شده باشد چه بدتر.',
    progressMiddle: (v, n) => `از ${v}: میانهٔ ${n} پروتکل.`,
    progressHow: 'تفاوت وقتی به حساب می‌آید که دست‌کم نُه جفت از هر ده جفت اجرا آن را نشان دهد. بالای خط میانی یعنی عدد از نخستین انتشار اندازه‌گیری‌شده بهتر است. نسخه‌هایی که اینجا نیستند برای همهٔ سیستم‌ها منتشر نشده‌اند.',
    progressAll: 'همهٔ پروتکل‌ها، میانه',
    listsStep: { start: 'راه‌اندازی با فهرست بزرگ، ms', starting: 'حافظه هنگام بارگذاری فهرست بزرگ، مگابایت', mem: 'حافظه با فهرست بزرگ، مگابایت' },
    progressLeads: { down_cpu: 'زمان پردازندهٔ کمتر برای یک دانلود', many: 'سریع‌تر در هشت دانلود هم‌زمان' },
    since: (v) => `از ${v}`,
    step: (v, before, c) => `${v} پس از ${before}: بهتر ${c.better}، یکسان ${c.same}، بدتر ${c.worse}`,
    stepCaption: (v) => `آنچه ${v} تغییر داد، به تفکیک پروتکل و عدد`,
    history: 'نسخه به نسخه، در کنار قوی‌ترین موتور دیگر',
    historyLead: 'هر انتشار در کنار قوی‌ترین موتور دیگرِ همان اجرا آمده، چون ماشین‌ها از اجرایی به اجرای دیگر فرق دارند. بالای خط میانی یعنی Ghostlane جلوتر است. خود اعداد در راهنمای شناور هستند.',
    historyBreak: (v) => `تا ${v} سرور در همان شبکهٔ موتور بود، پس اعداد آن زمان را با اعداد امروز مقایسه نکنید.`,
    level1: 'برابر',
    historyOf: (name, what) => `${name}، ${what}، به تفکیک انتشار`,
    largeList: 'حافظه با فهرست بزرگ',
    others: 'جاهایی که دیگران جلوترند',
    none: 'در این اندازه‌گیری هیچ‌کس جلوتر نبود.',
    otherLine: (line, what, engine, theirs, ours, v) => `${line}. ${what}: ‏${engine} ${theirs}، ‏Ghostlane ${ours} (اندازه‌گیری برای ${v}).`,
    all: (v) => `همهٔ اعداد جدول انتشار ${v}`,
    allLead: 'همهٔ اعداد جدول اینجاست، حتی آن‌هایی که موتور دیگری جلوتر است. هیچ ردیفی پنهان نشده.',
    not: 'آنچه این اندازه‌گیری‌ها نشان نمی‌دهند',
    notEnd: 'آنچه اینجا کم است، به سود هر کس که باشد، به اندازه‌گیری‌ها اضافه می‌شود. اگر چیزی در حق موتور دیگری بی‌انصافی است، اشتباه است و گزارشش کنید:',
    issues: 'ثبت issue',
    how: 'چطور اندازه‌گیری می‌شود',
    howPoints: (tries) => [
      'روی ماشین‌های GitHub: کد منبعی که همهٔ برنامه‌های Ghostlane از آن ساخته می‌شوند و نسخه‌های رسمی Linux موتورهای دیگر.',
      'در هر لحظه یک برنامه اجرا می‌شود و یک رشتهٔ پردازنده دارد.',
      'سرور همان سرورِ خودِ پروتکل است یا سرور موتوری که بیشتر مردم با آن راهش می‌اندازند. در شبکهٔ جداگانه‌ای روی همان ماشین است، مثل کامپیوتر دیگری با یک کابل در میان.',
      'آنچه جابه‌جا می‌شود TLS 1.3 است، مثل تقریباً همهٔ ترافیک یک کاربر.',
      `هر عدد جدول، مقدار میانی از ${tries} بار اجراست.`,
      'حافظه همان چیزی است که خودِ موتور نگه می‌دارد.',
    ],
    setup: 'تنظیم موتورهای دیگر',
    setupText: 'هر موتور تنظیماتی را می‌گیرد که مستندات خودش داده، بدون هیچ دست‌کاری.',
    linesFile: 'تنظیمات همهٔ موتورها',
    enginesFile: 'نسخه‌ها و مجموع‌های کنترلی‌شان',
    repeat: 'خودتان تکرار کنید',
    repeatText: 'روی یک کامپیوتر Linux که کار دیگری ندارد:',
    noComputer: 'بدون کامپیوتر: مخزن را fork کنید، Actions را باز کنید، Speed را انتخاب کنید و Run workflow را بزنید. همان workflow است، روی همان نوع ماشینی که انتشارها را اندازه می‌گیرد.',
    docs: 'روش کامل اندازه‌گیری (انگلیسی)',
    run: 'اجرایی که این اعداد از آن است',
    files: 'خود فایل‌ها',
  },
};

// The numbers of the method stand in the data, never in the words.
for (const words of Object.values(WORDS)) {
  for (const key of ['numbers', 'short', 'long']) {
    for (const name of Object.keys(words[key])) words[key][name] = words[key][name].replace('{n}', speed.method?.connections);
  }
}

const nameOf = (id, words) => (PROTOCOLS[id].note ? `${PROTOCOLS[id].name}, ${words.notes[PROTOCOLS[id].note]}` : PROTOCOLS[id].name);

// what a number is called with its unit: with the large list it is another number
const longOf = (line, name, words) => (line === 'lists'
  ? words.long[{ mem: 'listsMem', start: 'listsStart', starting: 'listsStarting' }[name]] ?? words.long[name]
  : words.long[name]);

/** Horizontal bars of the four engines; `limit` draws a line across them. */
function Bars({ title, values, lang, limit }) {
  const engines = FOUR.filter((e) => values?.[e] !== undefined);
  if (!engines.length) return null;
  const most = Math.max(limit ?? 0, ...engines.map((e) => values[e])) * 1.02;
  return (
    <figure className="bm-bars">
      <figcaption>{title}</figcaption>
      <ul dir="ltr">
        {engines.map((engine) => (
          <li key={engine} data-engine={engine}>
            <span>{TITLES[engine]}</span>
            <i aria-hidden="true">
              <b style={{ width: `${(values[engine] / most) * 100}%` }} />
              {limit && <u style={{ left: `${(limit / most) * 100}%` }} />}
            </i>
            <strong>{number(values[engine], lang)}</strong>
          </li>
        ))}
      </ul>
    </figure>
  );
}

function Figure({ title, values, lang }) {
  if (values?.ghostlane === undefined) return null;
  return (
    <figure className="bm-figure">
      <figcaption>{title}</figcaption>
      <strong dir="ltr">{number(values.ghostlane, lang)}</strong>
      <ul dir="ltr">
        {FOUR.slice(1).filter((e) => values[e] !== undefined).map((e) => <li key={e}>{TITLES[e]} {number(values[e], lang)}</li>)}
      </ul>
    </figure>
  );
}

/** The hours: what a minute is made of, what each engine held at the start and at the end, and the chart. */
function Hours({ hours, minute, words, lang }) {
  const { points } = hours;
  const n = hours.minutes / 60;
  const ends = (engine) => [points[engine].find((v) => v !== null), points[engine].findLast((v) => v !== null)];
  const engines = FOUR.filter((e) => points[e]);
  const others = engines.slice(1).map((e) => words.hoursOther(TITLES[e], ...ends(e).map((v) => number(v, lang))));
  // grows: the last hour holds more than a tenth over the hour halfway; said only of a run long enough to have both
  const hour = 60 / hours.every;
  const middle = (values) => [...values].sort((a, b) => a - b)[values.length >> 1];
  const long = n >= 3;
  const growing = !long ? [] : engines.filter((e) => {
    const values = points[e].filter((v) => v !== null);
    const from = Math.floor((values.length - hour) / 2);
    return middle(values.slice(-hour)) > 1.1 * middle(values.slice(from, from + hour));
  });
  const versions = engines.slice(1).map((e) => `${TITLES[e]} ${hours.engines[e] ?? ''}`.trim()).join(', ');
  return (
    <section className="container" id="hours">
      <h2>{words.hoursTitle(n)}</h2>
      <p>{words.hoursMinute(n, nameOf(hours.line, words), minute)}</p>
      <p>
        {words.hoursHeld(n, hours.every, ends('ghostlane').map((v) => number(v, lang)), others.join(words.comma))}
        {long && ` ${growing.length ? words.hoursGrowing(growing.map((e) => TITLES[e]).join(words.comma)) : words.hoursSettled}`}
      </p>
      <p className="bm-dim">{words.measured(hours.version, versions)}</p>
      <HoursChart hours={hours} title={words.hoursChart} words={words} lang={lang} />
      {hours.run && <p><a href={hours.run}>{words.run}</a></p>}
    </section>
  );
}

/** The numbers of a wide table, in the order they are read, under what they have in common. */
const GROUPS = {
  speed: ['many', 'down', 'up'],
  beside: ['page', 'call', 'many_wait'],
  far: ['far_page', 'far'],
  cpu: ['many_cpu', 'down_cpu', 'up_cpu', 'far_cpu', 'open_cpu'],
  memory: ['mem', 'open'],
  start: ['start'],
};

/** The groups with the numbers that `has` says are there. */
const grouped = (has) => Object.entries(GROUPS).map(([group, names]) => [group, names.filter(has)]).filter(([, names]) => names.length > 0);

/** The two rows above a wide table: what the numbers are about, and the numbers. */
function MapHead({ groups, words }) {
  return (
    <>
      <colgroup />
      {groups.map(([group, names]) => <colgroup key={group} span={names.length} />)}
      <thead>
        <tr>
          <th scope="col" rowSpan={2}>{words.protocol}</th>
          {groups.map(([group, names]) => <th key={group} scope="colgroup" colSpan={names.length}>{words.groups[group]}</th>)}
        </tr>
        <tr>
          {groups.flatMap(([group, names]) => names.map((name, at) => (
            <th key={name} scope="col" className={at === 0 ? 'bm-first' : undefined}>{words.short[name]}</th>
          )))}
        </tr>
      </thead>
    </>
  );
}

/** A number of protocols by numbers: how many times better than the best of the others. */
function ProtocolMap({ rows, version, words, lang, onPick }) {
  const groups = grouped((c) => rows.some((r) => r.cells[c]));
  const columns = groups.flatMap(([, names]) => names);
  return (
    <div className="bm-scroll bm-wide" tabIndex={0} role="region" aria-label={words.mapCaption(version)}>
      <table className="bm-map">
        <caption className="bm-sr">{words.mapCaption(version)}</caption>
        <MapHead groups={groups} words={words} />
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>
              <th scope="row">{nameOf(row.id, words)}</th>
              {columns.map((column) => {
                const cell = row.cells[column];
                if (!cell) return <td key={column}><span>–</span></td>;
                const [engine, , ratio, state] = cell.best;
                const strong = state === 'ahead' ? Math.min(1, 0.22 + 0.28 * Math.log2(ratio)) : 0;
                return (
                  <td key={column}>
                    <button
                      type="button"
                      className={`bm-${state}`}
                      style={state === 'ahead' ? { '--bm-strong': `${Math.round(strong * 100)}%` } : undefined}
                      onClick={() => onPick(row.id, column)}
                      aria-label={`${nameOf(row.id, words)}, ${words.numbers[column]}: ${times(ratio, lang)}, ${words[state]} ${words.against(TITLES[engine])}`}
                    >
                      <bdi dir="ltr">{state === 'behind' ? '▼ ' : ''}{times(ratio, lang)}</bdi>
                    </button>
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

// what the table measures beside speed and memory
const FURTHER = ['far_page', 'far', 'far_cpu', 'call', 'open_cpu'];

const ALL = ['many', 'down', 'up', 'page', 'call', 'far_page', 'far', 'far_cpu', 'down_cpu', 'up_cpu', 'many_cpu', 'open_cpu', 'rest', 'mem', 'open', 'starting', 'start'];

/** Every number of a release's table, for every protocol. */
function EveryNumber({ table, words, lang }) {
  const engines = ['ghostlane', 'singbox', 'xray', 'mihomo', 'previous'];
  return (
    <>
      {Object.keys(PROTOCOLS).filter((line) => table.values[line]).map((line) => {
        const rows = ALL.filter((name) => table.values[line][name]);
        const here = engines.filter((e) => rows.some((name) => table.values[line][name][e] !== undefined));
        return (
          <details key={line} className="gl-question">
            <summary>{nameOf(line, words)}</summary>
            <div className="bm-scroll" tabIndex={0} role="region" aria-label={nameOf(line, words)}>
              <table className="bm-every">
                <thead>
                  <tr>
                    <th scope="col" />
                    {here.map((e) => <th key={e} scope="col">{e === 'previous' ? words.before(table.engines.previous ?? '') : TITLES[e]}</th>)}
                  </tr>
                </thead>
                <tbody>
                  {rows.map((name) => (
                    <tr key={name}>
                      <th scope="row">{longOf(line, name, words)}</th>
                      {here.map((e) => <td key={e}><bdi dir="ltr">{number(table.values[line][name][e], lang)}</bdi></td>)}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </details>
        );
      })}
    </>
  );
}

const HISTORY = ['many', 'down', 'up', 'down_cpu', 'mem', 'open', 'lists', 'page'];

function ByRelease({ history, apart, words, lang }) {
  const protocols = Object.keys(PROTOCOLS).filter((id) => id !== 'lists' && id !== 'reality' && history.some((h) => h.lines[id]?.many));
  const [chosen, setChosen] = useState(protocols.includes('hysteria2') ? 'hysteria2' : protocols[0]);
  const group = (id) => (
    <div className="bm-grid">
      {HISTORY.map((name) => {
        // the large list is measured on VLESS + Reality alone
        const line = name === 'lists' ? 'lists' : id;
        const key = name === 'lists' ? 'mem' : name;
        const points = history.map((h) => ({ version: h.version, ...h.lines[line]?.[key] }));
        if (name === 'lists' && id !== 'reality') return null;
        if (!points.some((p) => p.ratio)) return null;
        const what = name === 'lists' ? words.largeList : words.numbers[name === 'mem' ? 'mem' : name];
        return <HistoryChart key={name} title={what} label={words.historyOf(nameOf(id, words), what)} points={points} apart={apart} lang={lang} />;
      })}
    </div>
  );
  return (
    <>
      <h3>{nameOf('reality', words)}</h3>
      {group('reality')}
      {chosen && (
        <>
          <p className="bm-pick">
            <label htmlFor="bm-history">{words.protocol}</label>
            <select id="bm-history" value={chosen} onChange={(e) => setChosen(e.target.value)}>
              {protocols.map((id) => <option key={id} value={id}>{nameOf(id, words)}</option>)}
            </select>
          </p>
          {group(chosen)}
        </>
      )}
    </>
  );
}

const STEPS = [...STEP, ...STEP_LATER];
const LISTS_STEP = ['start', 'starting', 'mem'];

/** What one release changed: how many times better each number became, `=` where nothing did for certain. */
function StepMap({ step, words, lang }) {
  const rows = Object.keys(PROTOCOLS).filter((id) => id !== 'lists' && step.lines[id]);
  const groups = grouped((name) => STEPS.includes(name) && rows.some((id) => step.lines[id][name]));
  const numbers = groups.flatMap(([, names]) => names);
  const lists = LISTS_STEP.filter((name) => step.lines.lists?.[name]);
  const told = ([now, was]) => `${number(was, lang)} → ${number(now, lang)}`;
  return (
    <>
      <div className="bm-scroll" tabIndex={0} role="region" aria-label={words.stepCaption(step.version)}>
        <table className="bm-map">
          <caption className="bm-sr">{words.stepCaption(step.version)}</caption>
          <MapHead groups={groups} words={words} />
          <tbody>
            {rows.map((id) => (
              <tr key={id}>
                <th scope="row">{nameOf(id, words)}</th>
                {numbers.map((name) => {
                  const cell = step.lines[id][name];
                  if (!cell) return <td key={name}><span>–</span></td>;
                  const [, , ratio, change] = cell;
                  const strong = Math.min(1, 0.22 + 0.28 * Math.log2(Math.max(1, ratio)));
                  return (
                    <td key={name} title={told(cell)}>
                      <span
                        className={{ better: 'bm-ahead', worse: 'bm-behind', same: 'bm-same' }[change]}
                        style={change === 'better' ? { '--bm-strong': `${Math.round(strong * 100)}%` } : undefined}
                      >
                        <bdi dir="ltr">{change === 'same' ? '=' : `${change === 'worse' ? '▼ ' : ''}${times(ratio, lang)}`}</bdi>
                      </span>
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {lists.length > 0 && (
        <ul>
          {lists.map((name) => (
            <li key={name}>
              {words.listsStep[name]}: <bdi dir="ltr">{told(step.lines.lists[name])} ({step.lines.lists[name][3] === 'same' ? '=' : times(step.lines.lists[name][2], lang)})</bdi>
            </li>
          ))}
        </ul>
      )}
    </>
  );
}

/** Where every number of ours has come since the first release measured, and what each release did to it. */
function Progress({ progress, connections, words, lang }) {
  const { first, steps, since, all } = progress;
  const protocols = Object.keys(PROTOCOLS).filter((id) => id !== 'lists' && since[id]);
  const [chosen, setChosen] = useState('all');
  const versions = [first, ...steps.map((step) => step.version)];
  const chart = (line, name, way, title) => {
    // a protocol that came later starts from the release before its first step
    const points = versions.map((version, i) => {
      const ratio = (i ? way[i - 1] : null) ?? ((way[i] ?? null) === null ? null : 1);
      const [now, was] = (i && steps[i - 1].lines[line]?.[name]) || [];
      const own = now === undefined ? '' : ` ${number(was, lang)} → ${number(now, lang)},`;
      return { version, ratio, said: i ? `${version}:${own} ${times(ratio ?? 1, lang)} ${words.since(first)}` : version };
    });
    return <RatioChart key={`${line} ${name}`} title={title} label={words.historyOf(line ? nameOf(line, words) : words.progressAll, title)} points={points} say={(p) => p.said} lang={lang} />;
  };
  const leads = ['page', 'open', 'down_cpu', 'many'].filter((name) => all[name]?.at(-1) > LEVEL);
  const counts = (step) => {
    const out = { better: 0, same: 0, worse: 0 };
    for (const numbers of Object.values(step.lines)) for (const cell of Object.values(numbers)) out[cell[3]] += 1;
    return out;
  };
  return (
    <>
      {leads.length > 0 && (
        <>
          <ul className="bm-leads">
            {leads.map((name) => {
              const said = words.progressLeads[name] ?? words.leads[name];
              return (
                <li key={name}>
                  <strong dir="ltr">{times(all[name].at(-1), lang)}</strong>
                  <p>{typeof said === 'function' ? said(connections) : said}</p>
                </li>
              );
            })}
          </ul>
          <p className="bm-dim">{words.progressMiddle(first, progress.protocols)}</p>
        </>
      )}
      <p className="bm-pick">
        <label htmlFor="bm-progress">{words.protocol}</label>
        <select id="bm-progress" value={chosen} onChange={(e) => setChosen(e.target.value)}>
          <option value="all">{words.progressAll}</option>
          {protocols.map((id) => <option key={id} value={id}>{nameOf(id, words)}</option>)}
        </select>
      </p>
      <div className="bm-grid bm-sparks">
        {STEPS.filter((name) => (chosen === 'all' ? all : since[chosen])[name]).map((name) => (chosen === 'all'
          ? chart(null, name, all[name], words.numbers[name])
          : chart(chosen, name, since[chosen][name], words.numbers[name])))}
        {chosen === 'all' && LISTS_STEP.filter((name) => since.lists?.[name]).map((name) => chart('lists', name, since.lists[name], words.listsStep[name]))}
      </div>
      <p className="bm-dim">{words.progressHow}</p>
      {[...steps].reverse().map((step, i) => (
        <details key={step.version} className="gl-question" open={i === 0}>
          <summary>{words.step(step.version, step.before, counts(step))}</summary>
          <StepMap step={step} words={words} lang={lang} />
        </details>
      ))}
    </>
  );
}

export default function Benchmarks() {
  const { i18n: { currentLocale } } = useDocusaurusContext();
  const lang = WORDS[currentLocale] ? currentLocale : 'en';
  const words = WORDS[lang];
  const { table, series, method } = speed;
  const peaksOf = (series?.peaks) ?? {};
  const first = peaksOf.grpc ? 'grpc' : series?.protocols[0];
  const [loadProtocol, setLoadProtocol] = useState(first);
  const [picked, setPicked] = useState({ protocol: series?.protocols.includes('reality') ? 'reality' : series?.protocols[0], number: null });
  const [hydrated, setHydrated] = useState(false);
  useEffect(() => setHydrated(true), []);
  const engineList = FOUR.slice(1).map((e) => `${TITLES[e]} ${speed.engines[e] ?? ''}`.trim()).join(', ');
  const pick = (protocol, name) => {
    if (!series?.protocols.includes(protocol)) return;
    setPicked({ protocol, number: name });
    // the chart itself is there after the points are loaded
    document.getElementById('charts')?.scrollIntoView();
  };
  const at = (file) => `${REPO}/blob/v${speed.version}/${file}`;
  const reality = table?.values.reality ?? {};
  const further = Object.keys(PROTOCOLS).filter((id) => FURTHER.some((name) => table?.values[id]?.[name]));
  const [farProtocol, setFarProtocol] = useState(further.includes('reality') ? 'reality' : further[0]);
  const lists = table?.values.lists ?? {};
  const tries = table?.tries;
  // the typical lead, memory first; a number that is level has no place among them
  const leads = ['mem', 'open', 'down', 'page'].filter((name) => speed.leads[name] > LEVEL);
  // what the release's table says otherwise than the long measurement, said right under the headline
  const tableBehind = speed.source === 'series' ? speed.behind.filter((b) => b.from === 'table') : [];
  return (
    <Layout title={words.title} description={words.description} wrapperClassName="gl-home bm">
      <main>
        <section className="container">
          <p className="gl-label">{words.kicker}</p>
          <h1 className="bm-headline">{words.headline(speed.counts, words.from[speed.source](speed.version))}</h1>
          {tableBehind.length > 0 && (
            <p className="bm-second">{words.tableToo(tableBehind[0].version, tableBehind.length)} <a href="#others">{words.seeThem}</a></p>
          )}
          <p className="gl-lead">{words.lead} <a href="#repeat">{words.repeatLink}</a></p>
          {leads.length > 0 && (
            <>
              <ul className="bm-leads">
                {leads.map((name) => (
                  <li key={name}>
                    <strong dir="ltr">{times(speed.leads[name], lang)}</strong>
                    <p>{typeof words.leads[name] === 'function' ? words.leads[name](method.connections) : words.leads[name]}</p>
                  </li>
                ))}
              </ul>
              <p className="bm-dim">{words.middle(speed.map.length)}</p>
            </>
          )}
          <p className="bm-dim">{words.measured(speed.version, engineList)}</p>
        </section>

        {lists.starting && (
          <section className="container">
            <h2>{words.memory}</h2>
            <p>{words.memoryLead(number(method.sites, lang))}</p>
            <div className="bm-two">
              <Bars title={words.starting} values={lists.starting} lang={lang} limit={method.limit} />
              <Bars title={words.rest} values={lists.mem} lang={lang} limit={method.limit} />
            </div>
            <p className="bm-limit">{words.limit(method.limit)}</p>
            <p className="bm-dim">{words.notPhone} Ghostlane {table.version}.</p>
          </section>
        )}

        {series && (
          <section className="container">
            <h2>{words.load}</h2>
            <p>{words.loadLead} Ghostlane {series.version}.</p>
            <p className="bm-pick">
              <label htmlFor="bm-load">{words.protocol}</label>
              <select id="bm-load" value={loadProtocol} onChange={(e) => setLoadProtocol(e.target.value)}>
                {series.protocols.map((id) => <option key={id} value={id}>{nameOf(id, words)}</option>)}
              </select>
            </p>
            <div className="bm-two">
              <Bars title={words.peakOver(nameOf(loadProtocol, words))} values={peaksOf[loadProtocol]?.g} lang={lang} />
              <Bars title={words.peakOpen(method.connections)} values={peaksOf[loadProtocol]?.o} lang={lang} />
            </div>
            <Legend engines={FOUR} />
            <div className="bm-two">
              <LoadChart version={series.version} protocol={loadProtocol} kind="g" title={words.whole} words={words} lang={lang} />
              <LoadChart version={series.version} protocol={loadProtocol} kind="o" title={words.open(method.connections)} words={words} lang={lang} />
            </div>
          </section>
        )}

        {reality.many && (
          <section className="container">
            <h2>{words.speed}</h2>
            <p className="bm-dim">{nameOf('reality', words)}, Ghostlane {table.version}.</p>
            <div className="bm-three">
              <Figure title={words.one} values={reality.down} lang={lang} />
              <Figure title={words.eight} values={reality.many} lang={lang} />
              <Figure title={words.page(method.page)} values={reality.page} lang={lang} />
            </div>
            <p>{words.speedLead} {words.speedWhy}</p>
            <div className="bm-two">
              <Bars title={words.cpu} values={reality.down_cpu} lang={lang} />
              <Bars title={words.wait(method.page)} values={reality.page} lang={lang} />
            </div>
          </section>
        )}

        {further.length > 0 && (
          <section className="container">
            <h2>{words.further}</h2>
            <p>{words.furtherLead(method)} Ghostlane {table.version}.</p>
            <p className="bm-pick">
              <label htmlFor="bm-further">{words.protocol}</label>
              <select id="bm-further" value={farProtocol} onChange={(e) => setFarProtocol(e.target.value)}>
                {further.map((id) => <option key={id} value={id}>{nameOf(id, words)}</option>)}
              </select>
            </p>
            <div className="bm-two">
              {FURTHER.map((name) => (
                <Bars key={name} title={`${words.long[name]} (${NUMBERS[name] > 0 ? words.more : words.less})`} values={table.values[farProtocol][name]} lang={lang} />
              ))}
            </div>
          </section>
        )}

        <section className="container">
          <h2>{words.every}</h2>
          <p>{words.everyLead}</p>
          {speed.progress && <p>{words.everyOwn} <a href="#progress">{words.progress}</a>.</p>}
          {speed.map.some((row) => row.cells.far) && <p className="bm-dim">{words.everyFar(method.line)}</p>}
          <ProtocolMap rows={speed.map} version={speed.version} words={words} lang={lang} onPick={pick} />
          {series && hydrated && (
            <ProtocolCharts
              version={series.version}
              protocols={series.protocols.map((id) => [id, nameOf(id, words)])}
              picked={picked}
              onProtocol={(protocol) => setPicked({ protocol, number: null })}
              words={words}
              lang={lang}
              previous={series.engines.previous ? words.before(series.engines.previous) : null}
            />
          )}
        </section>

        {speed.hours && <Hours hours={speed.hours} minute={method.minute} words={words} lang={lang} />}

        {speed.progress && (
          <section className="container" id="progress">
            <h2>{words.progress}</h2>
            <p>{words.progressLead}</p>
            <Progress progress={speed.progress} connections={method.connections} words={words} lang={lang} />
          </section>
        )}

        {speed.history.length > 0 && (
          <section className="container">
            <h2>{words.history}</h2>
            <p>{words.historyLead}</p>
            {speed.history.some((h) => upTo(h.version, method.apart)) && <p className="bm-dim">{words.historyBreak(method.apart)}</p>}
            <ByRelease history={speed.history} apart={method.apart} words={words} lang={lang} />
          </section>
        )}

        <section className="container" id="others">
          <h2>{words.others}</h2>
          {speed.behind.length === 0 ? <p>{words.none}</p> : (
            <ul>
              {speed.behind.map((b) => (
                <li key={`${b.version} ${b.line} ${b.number}`}>
                  {words.otherLine(nameOf(b.line, words), longOf(b.line, b.number, words), TITLES[b.engine], number(b.theirs, lang), number(b.ours, lang), b.version)}
                </li>
              ))}
            </ul>
          )}
          {table && (
            <>
              <h3>{words.all(table.version)}</h3>
              <p>{words.allLead}</p>
              <EveryNumber table={table} words={words} lang={lang} />
            </>
          )}
        </section>

        <section className="container">
          <h2>{words.not}</h2>
          <ul>
            {NOT_SHOWN.filter((point) => !reality[point.until] && !(point.id === 'hours' && speed.hours)).map((point) => <li key={point.id}>{point[lang]}</li>)}
          </ul>
          <p>{words.notEnd} <a href={`${REPO}/issues`}>{words.issues}</a>.</p>
        </section>

        <section className="container">
          <h2>{words.how}</h2>
          <ul>
            {words.howPoints(tries ?? 5).map((text) => <li key={text}>{text}</li>)}
          </ul>
          <h3>{words.setup}</h3>
          <p>{words.setupText}</p>
          <ul>
            <li><a href={at('scripts/speed/lines.py')}>{words.linesFile}</a> <code dir="ltr">scripts/speed/lines.py</code></li>
            <li><a href={at('scripts/speed/engines.json')}>{words.enginesFile}</a> <code dir="ltr">scripts/speed/engines.json</code></li>
          </ul>
          <h3 id="repeat">{words.repeat}</h3>
          <p>{words.repeatText}</p>
          <pre dir="ltr" tabIndex={0}><code>{speed.commands.join('\n')}</code></pre>
          <p>{words.noComputer}</p>
          <ul>
            <li><a href={`${REPO}/blob/main/docs/speed.md`}>{words.docs}</a></li>
            {speed.run && <li><a href={speed.run}>{words.run}</a></li>}
            {!speed.run && table?.run && <li><a href={table.run}>{words.run} ({table.version})</a></li>}
          </ul>
          <p>{words.files}:</p>
          <ul>
            {speed.files.map((f) => <li key={f.url}><a href={f.url} dir="ltr">{f.version} {f.name}</a></li>)}
          </ul>
        </section>
      </main>
    </Layout>
  );
}
