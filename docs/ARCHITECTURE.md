# ARCHITECTURE — L2 Interlude AI Bots

Читать по разделам, не целиком. Разделы: 1 Принципы · 2 Структура папок · 3 Слои · 4 Файлы модуля ·
5 Данные · 6 Контракт LLM · 7 Крючки в ядре · 8 Бюджет ресурсов · 9 Этапы · 10 База знаний (KB) ·
11 Кастомные правила сервера · 12 Стратегия развития бота · 13 Концепция «живого» бота · 13a Чат и команды · 14 «Живой сервер»: блоки A–I.

---

## Оглавление

<!-- dev-docs:toc begin -->
Разделы архитектуры лежат по одному в `docs/architecture/<номер>-<тема>.md`; номер — тот же, что в ссылках «ARCHITECTURE 18zzh»
из `CLAUDE.md` и кода. Новый раздел — новым файлом, строку сюда добавит `split`. Раздел, дописанный сюда по-старому, выносит в файл
`python tools/dev_docs_test/dev_docs.py split` — он же пересобирает это оглавление и указатель модулей `docs/dev/module-index.md`.
Проверка — `python tools/dev_docs_test/dev_docs.py check`. Таблицу руками не править.

| Раздел | Файл | Заголовок |
|---|---|---|
| 1 | [01-principy.md](architecture/01-principy.md) | Принципы |
| 2 | [02-struktura-papok.md](architecture/02-struktura-papok.md) | Структура папок |
| 3 | [03-sloi.md](architecture/03-sloi.md) | Слои |
| 4 | [04-fajly-modulya.md](architecture/04-fajly-modulya.md) | Файлы модуля (42 файла, лимит ~800 строк каждый; превышение пользователь считает некритичным) |
| 5 | [05-dannye.md](architecture/05-dannye.md) | Данные (`dist/game/data/aibots/`) |
| 6 | [06-kontrakt-llm.md](architecture/06-kontrakt-llm.md) | Контракт LLM |
| 7 | [07-kryuchki-v-yadre.md](architecture/07-kryuchki-v-yadre.md) | Крючки в ядре (`// AIBOTS-HOOK`) |
| 8 | [08-byudzhet-resursov.md](architecture/08-byudzhet-resursov.md) | Бюджет ресурсов (32 ГБ RAM, Ryzen 5 5500U, RTX 3050 Ti 4 ГБ) |
| 9 | [09-etapy.md](architecture/09-etapy.md) | Этапы |
| 10 | [10-baza-znanij.md](architecture/10-baza-znanij.md) | База знаний (KB) |
| 10a | [10a-znaniya-sverh-datapack.md](architecture/10a-znaniya-sverh-datapack.md) | Знания сверх datapack: клиент, сленг, гайды (R2, 2026-10-29) |
| 11 | [11-kastomnye-pravila-servera.md](architecture/11-kastomnye-pravila-servera.md) | Кастомные правила сервера |
| 12 | [12-strategiya-razvitiya-bota.md](architecture/12-strategiya-razvitiya-bota.md) | Стратегия развития бота (что AiBrain берёт из KB) |
| 13b | [13b-dvizhenie-i-chestnaya-rech.md](architecture/13b-dvizhenie-i-chestnaya-rech.md) | Движение и честная речь (I1, 2026-10-29) |
| 13a | [13a-chat-i-komandy.md](architecture/13a-chat-i-komandy.md) | Чат и команды (реализовано, этап 1.6) |
| 13 | [13-koncepciya-zhivogo-bota.md](architecture/13-koncepciya-zhivogo-bota.md) | Концепция «живого» бота (черновик, 2026-10-29) |
| 14 | [14-zhivoj-server.md](architecture/14-zhivoj-server.md) | «Живой сервер» — целевое поведение и блоки реализации (v2, 2026-10-29) |
| 14a | [14a-ekonomika-botov-v1.md](architecture/14a-ekonomika-botov-v1.md) | Экономика ботов v1 (2026-10-29, ждёт теста) |
| 15 | [15-pamyat-i-razvitie-botov.md](architecture/15-pamyat-i-razvitie-botov.md) | Память и развитие ботов (план, 2026-10-29) |
| 16 | [16-agent-s-instrumentami.md](architecture/16-agent-s-instrumentami.md) | Агент с инструментами (I9, 2026-10-29) |
| 17 | [17-bot-igrok-v3.md](architecture/17-bot-igrok-v3.md) | Бот-игрок v3: карьера, знания, дороги (план 2026-10-29, релизы R1–R8 в STATUS) |
| 17a | [17a-dorogi-i-stoyanki-mobov.md](architecture/17a-dorogi-i-stoyanki-mobov.md) | Дороги и стоянки мобов (R1, 2026-10-29) |
| 17b | [17b-kvesty-i-professii.md](architecture/17b-kvesty-i-professii.md) | Квесты и профессии (R3, 2026-10-30) |
| 18 | [18-zhizn-botov.md](architecture/18-zhizn-botov.md) | Жизнь ботов: личность, сага, карьера, PvP (R4, 2026-10-30) |
| 18a | [18a-dve-modeli-prioritet-igroka.md](architecture/18a-dve-modeli-prioritet-igroka.md) | R4-fix: две модели, приоритет игрока, обучение дорогам (2026-10-30) |
| 18b | [18b-vyzhivanie-shmot-shtraf-smerti.md](architecture/18b-vyzhivanie-shmot-shtraf-smerti.md) | R4-fix2: выживание, шмот, штраф смерти, просьбы о помощи (2026-10-30) |
| 18c | [18c-pobeg-razbor-smertej-agr.md](architecture/18c-pobeg-razbor-smertej-agr.md) | R4-fix2b: побег, разбор смертей, агр в дороге, копилка = шмот (2026-10-30, по замечаниям пользователя) |
| 18d | [18d-plavnaya-hodba-chestnye-slova.md](architecture/18d-plavnaya-hodba-chestnye-slova.md) | R4-fix3: плавная ходьба, честные слова, послушание (2026-10-30, по проверке R4-fix2) |
| 17c | [17c-graf-mira.md](architecture/17c-graf-mira.md) | Граф мира: дорога из любой точки в любую (R5-W, 2026-10-30) |
| 10b | [10b-vneshnyaya-baza-l2db-ru.md](architecture/10b-vneshnyaya-baza-l2db-ru.md) | Внешняя база l2db.ru (R5-K, 2026-10-30) |
| 18e | [18e-ruki-igroka-i-navyki.md](architecture/18e-ruki-igroka-i-navyki.md) | Руки игрока и навыки файлами (R5-S, 2026-10-30) |
| 18f | [18f-ne-zastrevat.md](architecture/18f-ne-zastrevat.md) | N1: не застревать (2026-11-05, по ночи 30–31.10) |
| 18g | [18g-yadro-odna-cel-kvest.md](architecture/18g-yadro-odna-cel-kvest.md) | Ядро: одна цель, квест не бросается, решения моделью, траты по роли (Core, 2026-11-06) |
| 18h | [18h-doroga-vsegda-nahoditsya-dveri.md](architecture/18h-doroga-vsegda-nahoditsya-dveri.md) | Core 06.11b: дорога всегда находится, двери, SoE 10 с, хил, окно ГМа, навыки ИИ (2026-11-06, по прогону 06.11) |
| 18i | [18i-vmeste-s-20-urovnya.md](architecture/18i-vmeste-s-20-urovnya.md) | Фаза 2: вместе с 20 уровня — группы ботов и рынок бафов (2026-11-06, пожелание пользователя + квиз) |
| 18j | [18j-pachka-prikryvaet-svoih-dueli.md](architecture/18j-pachka-prikryvaet-svoih-dueli.md) | Фаза 2b: пачка прикрывает своих, дуэли, PvP по флагу, PK (2026-11-06, пожелание пользователя + квиз) |
| 18k | [18k-vstrecha-dvuh-botov-boj.md](architecture/18k-vstrecha-dvuh-botov-boj.md) | Core 06.11e: встреча двух ботов, бой по дороге, обход агра, ТП ГМа, окно ГМа на доске (2026-11-06, по прогону 22:01–22:11 и отзыву пользователя) |
| 18l | [18l-voda-shmot-po-klassu.md](architecture/18l-voda-shmot-po-klassu.md) | Core 07.11: вода, шмот по классу, профы вовремя, пати без тупиков, панель в Alt+B (2026-11-07, по ночи 07.11 и 8 пунктам пользователя) |
| 18m | [18m-pobeg-v-puti-tolko.md](architecture/18m-pobeg-v-puti-tolko.md) | Core 07.11c: побег в пути только издалека, повторное застревание, квестовые места через ГК, квесты не для ботов (2026-11-07, по прогону 16:33–18:42) |
| 18n | [18n-dostupnost-kvesta.md](architecture/18n-dostupnost-kvesta.md) | Core 07.11d: доступность квеста — у NPC, купоны на оружие (2026-11-07, по ответам пользователя) |
| 18o | [18o-redaktor-karty-dorog-v.md](architecture/18o-redaktor-karty-dorog-v.md) | U4: редактор карты дорог в браузере (2026-11-07, по просьбе пользователя) |
| 18p | [18p-okno-alt-b-po.md](architecture/18p-okno-alt-b-po.md) | Core 07.11f: окно Alt+B по размеру доски, HTML без вылета клиента (2026-11-07, по сообщению пользователя) |
| 18q | [18q-dengi-iz-sklada-na.md](architecture/18q-dengi-iz-sklada-na.md) | Core 08.11: деньги из склада на расходники, броня раньше оружия при Shadow, пати держатся, бафы игроку кодом, без петель (2026-11-14, по прогону 07.11–08.11) |
| 18r | [18r-kraft-svoimi-rukami.md](architecture/18r-kraft-svoimi-rukami.md) | Core 14.11: крафт своими руками — сет и оружие роли, SA, квесты на ресурсы, рынок ботов (2026-11-14, ответ пользователя) |
| 18s | [18s-shtraf-smerti-snimaetsya-zaryady.md](architecture/18s-shtraf-smerti-snimaetsya-zaryady.md) | Core 15.11: штраф смерти снимается, заряды бесплатно, бафы полным набором с пати, бот не «вылетает» после лавки (2026-11-15, прогон 14.11–15.11 и 4 пункта пользователя) |
| 18t | [18t-full-baf-po-professii.md](architecture/18t-full-baf-po-professii.md) | Core 15.11c: фулл баф по профессии — сильнейший скилл на каждый эффект, бафы обновляются, недостающее добавит второй баффер (2026-11-15, покупка пользователя и его шпаргалка) |
| 18u | [18u-pet-summonera-bafy-petu.md](architecture/18u-pet-summonera-bafy-petu.md) | Core 15.11e: пет суммонера, бафы пету, объявления бафферов, Рынок (NPC + Alt+B), торговля без лавок, крафт ÷3 (2026-11-15, вопросы и квиз пользователя) |
| 18v | [18v-2-ch-songam-densam.md](architecture/18v-2-ch-songam-densam.md) | Core 15.11f: 2 ч сонгам / денсам и всем бафам, баффер сам идёт к живому игроку, макет Рынка (2026-11-15, вечер; пользователь) |
| 18w | [18w-rynok-v-igre-po.md](architecture/18w-rynok-v-igre-po.md) | Core 15.11g: Рынок в игре по макету, боты продают выросший шмот и ставят WTB (2026-11-15, ночь; пользователь) |
| 18x | [18x-kristally-summonera-besplatno-resursy.md](architecture/18x-kristally-summonera-besplatno-resursy.md) | Core 16.11: кристаллы суммонера бесплатно, ресурсы и куски не в NPC, карма отмывается, вождь по приказу, общее смертельное место (2026-11-16, прогон после вайпа и пользователь) |
| 18y | [18y-snachala-bafy-potom-oplata.md](architecture/18y-snachala-bafy-potom-oplata.md) | Core 16.11e: сначала бафы, потом оплата; долги сделок с живыми игроками (2026-11-16, жалоба пользователя) |
| 18z | [18z-pety-posle-restarta-otdyh.md](architecture/18z-pety-posle-restarta-otdyh.md) | Core 17.11 / 17.11b / 17.11c: петы после рестарта, отдых в пати, плата и роли в пати, GHP, драки за мобов (2026-11-17, квиз пользователя) |
| 18za | [18za-stop-list-kvestov-pati.md](architecture/18za-stop-list-kvestov-pati.md) | Core 18.11: стоп-лист квестов, пати без простоя, Snipe, бафф пету, спор с оценкой сил, B = 2× C, без эха (2026-11-18, прогон 18.11 и квиз пользователя) |
| 18zb | [18zb-zhivye-razgovory.md](architecture/18zb-zhivye-razgovory.md) | Core 18.11b: живые разговоры — досье, память о собеседнике, режим беседы, сообщения по 105, приветствие (2026-11-18, квизы пользователя) |
| 18zc | [18zc-klany-alyansy-vary-i.md](architecture/18zc-klany-alyansy-vary-i.md) | Core 18.11c: кланы, альянсы, вары и переговоры, РБ-походы, клан-холлы, осады, PvP-таблица (2026-11-18, 10 квизов пользователя) |
| 18zd | [18zd-rb-pachkami-s-dopuskom.md](architecture/18zd-rb-pachkami-s-dopuskom.md) | Core 18.11d: РБ пачками с допуском по грейду, CC, помощь и жребий, эпики всеми кланами, варовцы на рейде, холл, наёмники, штаб, гербы (2026-11-18, квиз №2) |
| 18ze | [18ze-rb-po-urovnevym-gruppam.md](architecture/18ze-rb-po-urovnevym-gruppam.md) | Core 18.11e: РБ по уровневым группам, торговый чат, гербы с основания, SoE по ситуации, пулл к отдыхающим, окно Alt+B в сборке, отладка осады (2026-11-18, квиз вечером) |
| 18zf | [18zf-boj-v2.md](architecture/18zf-boj-v2.md) | Core 19.11: бой v2 — скиллы класса по назначению, дистанция и кайт, удар в спину, пет главный, фокус пати, ожидание реса, подготовка к осаде / РБ (2026-11-19, квиз) |
| 18zg | [18zg-sem-pechatej-gidy-v.md](architecture/18zg-sem-pechatej-gidy-v.md) | Core 19.11b: Семь Печатей, гиды в подземелья, Mammon в Гиране, Ancient Adena, Фестиваль Тьмы, манор (2026-11-19, квиз) |
| 18zh | [18zh-boj-po-gajdam.md](architecture/18zh-boj-po-gajdam.md) | Core 19.11c: бой по гайдам — шанс по формуле ядра, транс, хил к своим, кайт по дальности и скорости, фокус, отступление, осада (2026-11-19/20, квиз) |
| 18zi | [18zi-nagruzka-llm.md](architecture/18zi-nagruzka-llm.md) | Core 20.11: нагрузка ЛЛМ — хроника без вечного круга, драка = одно событие, стратегия по событию, потоки и кэш моделей (2026-11-20, квиз) |
| 18zj | [18zj-osady.md](architecture/18zj-osady.md) | Core 26.11: осады — пачки и задачи, план замка, смерть по расчёту времени, эскорт и перехват, голем, Mass Gatekeeper, боты «в сети» в клане (2026-11-26, квиз пользователя, 4 раунда) |
| 18zk | [18zk-laboratoriya-krafta-set-celikom.md](architecture/18zk-laboratoriya-krafta-set-celikom.md) | Core 26.11b: лаборатория крафта, сет целиком, один сет плана, A / S через Маммона, копилка S с 70, старое — соклановцу (2026-11-26, квиз пользователя, 3 раунда) |
| 18zl | [18zl-svoi-ne-cel-sliv.md](architecture/18zl-svoi-ne-cel-sliv.md) | Core 26.11c: свои не цель, слив Дестра под лимиты, закрытый клан лаборатории, отставшие боты, бесплатное не продаётся (2026-11-26/27, разбор первой лаборатории и квиз пользователя) |
| 18zm | [18zm-osada-kak-v-interlude.md](architecture/18zm-osada-kak-v-interlude.md) | Core 27.11: осада как в Interlude — одна сторона атаки, ворота важнее людей, оборона слоями, башни, Варсмит в каждом клане, тест сторон ГМа (2026-11-27, разбор теста Gludio и квиз пользователя, 3 раунда) |
| 18zn | [18zn-oborona-vnutri-zamka-sloyami.md](architecture/18zn-oborona-vnutri-zamka-sloyami.md) | Core 27.11c: оборона внутри замка слоями — снайперы на высотах, проходы держат ближники, дестров кайтят, ключник у дверей между залами, посты вручную (2026-11-27, жалоба пользователя «хаотично бегают по залу» и квиз, раунд 4) |
| 18zo | [18zo-boj-na-osade-aktivnee.md](architecture/18zo-boj-na-osade-aktivnee.md) | Core 27.11d: бой на осаде активнее, печать по лестнице, добивание ворот, чужие кланы вне осады, каст машин 30 с, ворота как ворота (H13) (2026-11-27, разбор теста 10:16 и квиз пользователя, раунд 5) |
| 18zp | [18zp-pechat-s-ploschadki-po.md](architecture/18zp-pechat-s-ploschadki-po.md) | Core 27.11e: печать с площадки по геодате, никто не стоит на старте, рес по правилам Interlude (H14), флаги, машины по стенам, ребаф, не кучей, альянс на одной стороне (2026-11-27, разбор теста 11:38 и квиз пользователя, раунд 6) |
| 18zq | [18zq-tp-start-testovoj-osady.md](architecture/18zq-tp-start-testovoj-osady.md) | Core 27.11f: TP-старт тестовой осады фуловым, банки маны всем ботам (2026-11-27, просьба пользователя и квиз, раунд 7) |
| 18zr | [18zr-petlya-stvorki-gnomy-po.md](architecture/18zr-petlya-stvorki-gnomy-po.md) | Core 27.11h: петля створки, гномы по разным целям, выстрел машины по двери, без драк через ворота (2026-11-27, квиз, раунд 8) |
| 18zs | [18zs-proryv-glavy-k-pechati.md](architecture/18zs-proryv-glavy-k-pechati.md) | Core 27.11i: прорыв главы к печати, зов у артефакта, порядок целей, карма и SoE после осады (2026-11-27, квиз, раунд 9) |
| 18zt | [18zt-podarok-a-s-poziciya.md](architecture/18zt-podarok-a-s-poziciya.md) | Core 27.11j: подарок A / S, позиция дальников, волна атаки, бафы по нужде (2026-11-27, квиз, раунд 10) |
| 18zu | [18zu-razbor-smertej-i-vospominaniya.md](architecture/18zu-razbor-smertej-i-vospominaniya.md) | Core 28.11: разбор смертей и воспоминания — на 4B, когда чат свободен (2026-11-28, квиз «вариант 2») |
| 18zv | [18zv-sumka-ne-zabivaetsya-zatochka.md](architecture/18zv-sumka-ne-zabivaetsya-zatochka.md) | Core 28.11b: сумка не забивается, заточка до +6, лайфстоуны в оружие, замена сгоревшего (2026-11-28, разбор лаборатории и квиз пользователя) |
| 18zw | [18zw-stoit-li-prodolzhat-konflikt.md](architecture/18zw-stoit-li-prodolzhat-konflikt.md) | Core 30.11: стоит ли продолжать конфликт — PvP-смерть не провал места, выход из затяжной вражды (2026-11-30, баг-репорт 29.11 п. 5 и квиз) |
| 18zx | [18zx-cepochki-pvp-koroche-belyh.md](architecture/18zx-cepochki-pvp-koroche-belyh.md) | Core 03.12: цепочки PvP короче, белых не добивают, красные моются на своих мобах и не ходят в город, дроп со смерти игрока поднимают и возвращают (2026-12-03, разбор прогона 01.12–02.12 и квиз) |
| 18zy | [18zy-dualy-v-gm-shope.md](architecture/18zy-dualy-v-gm-shope.md) | Core 03.12b: дуалы в ГМ-шопе, Варсмиты только на тестах, аугмент не падает, резерв сумки и «дорогие» предметы, Кенсел — случайные бафы, профессия первой, пати до 9, вражда народов словами (2026-12-03, квиз владельца) |
| 18zz | [18zz-proklyatoe-oruzhie-krasnye-u.md](architecture/18zz-proklyatoe-oruzhie-krasnye-u.md) | Core 04.12: проклятое оружие, красные у стражи и сброс кармы, бои за место раундами со сбором своих, пет, SoE не под мобом, бег, закрытые квесты профы (2026-12-04, разбор прогона 03.12 → 04.12 и квиз, 5 раундов) |
| 18zza | [18zza-racionalnaya-zakupka-rashodnikov.md](architecture/18zza-racionalnaya-zakupka-rashodnikov.md) | Core 05.12: рациональная закупка расходников — запас по своему расходу и доходу, всё платно, точка решения для модели (2026-12-05, квиз владельца, 3 раунда) |
| 18zzb | [18zzb-rashod-za-chasy-boya.md](architecture/18zzb-rashod-za-chasy-boya.md) | Core 06.12: расход за часы боя, реагенты (500 / дорогое 3–20), бронь на воскрешение, без Blessed на осаду (2026-12-06, квиз владельца) |
| 18zzc | [18zzc-razlom-zakryt-dlya-botov.md](architecture/18zzc-razlom-zakryt-dlya-botov.md) | Core 06.12c: Разлом закрыт для ботов (временно), бижа по средствам, цепочка ресурсов до базовых, таблица шмота по классам (2026-12-06, квиз владельца, 2 раунда) |
| 18zzd | [18zzd-dedlok-regiona-npe-mecha.md](architecture/18zzd-dedlok-regiona-npe-mecha.md) | Core 07.12: дедлок региона (H18), NPE меча (H16a), банки HP одной линией, поездка к продавцу, обмен 10–30 %, «спорные» тупики |
| 18zze | [18zze-mana-mistikov-rejty-pati.md](architecture/18zze-mana-mistikov-rejty-pati.md) | Core 07.12b: мана мистиков, рейты пати и петов, петля SoE в городе, квест 344, цены профессий, суммонеры |
| 18zzf | [18zzf-shmot-po-klassam.md](architecture/18zzf-shmot-po-klassam.md) | Core 08.12: шмот по классам — таблица владельца, сеты целиком, альтернативы, выбор нейронки; агр-скиллы по игрокам (2026-12-08, квиз, ADR-0034) |
| 18zzg | [18zzg-maketnik-panelej.md](architecture/18zzg-maketnik-panelej.md) | Макетник панелей `tools\panel_editor` (2026-12-09, квиз, ADR-0035) |
| 18zzh | [18zzh-sputnik-igroka-claude.md](architecture/18zzh-sputnik-igroka-claude.md) | Спутник игрока Claude: служба одному игроку, приход на зов, уровень вслед за хозяином (2026-12-09, квиз, 3 раунда, ADR-0036) |
| 18zzi | [18zzi-sputniki-etap-2.md](architecture/18zzi-sputniki-etap-2.md) | Спутники, этап 2: голос, облачная модель, силы рассказчика, «оживлённые» NPC, свидетели, страница «ИИ и спутники» (2026-12-09, квиз, 3 раунда, ADR-0037) |
| 18zzj | [18zzj-sputniki-haraktery-boltovnya-dejstviya.md](architecture/18zzj-sputniki-haraktery-boltovnya-dejstviya.md) | Спутники: характеры, болтовня, действия и умения «оживлённых», воплощения эпиков, транслит, правки зова и голоса (2026-12-10, квиз 09.12 ночь, ADR-0038) |
| 18zzk | [18zzk-sputniki-sily-po-slovu.md](architecture/18zzk-sputniki-sily-po-slovu.md) | Спутники: силы по слову хозяина без модели, имена существ, прямой прыжок зова, два режима голоса, приказы умений «оживлённым» (2026-12-10, квиз 10.12 ночь, ADR-0039) |
| 18zzl | [18zzl-proklyatye-mechi-21-vyhod.md](architecture/18zzl-proklyatye-mechi-21-vyhod.md) | Фиксы 10.12: проклятые мечи 21+, выход из Рифта выше боя, кач по старшему, веер спутников, клан-испытание живого игрока (2026-12-10, квиз 10.12 день, ADR-0040) |
| 18zzm | [18zzm-russkij-chat-v-kliente.md](architecture/18zzm-russkij-chat-v-kliente.md) | Русский чат в клиенте: шаг 26 — 4 байта nwindow.dll, русский шрифт, раздача игрокам (2026-12-10 вечер, квизы, ADR-0043) |
| 18zzn | [18zzn-svip-do-rezultata-strely.md](architecture/18zzn-svip-do-rezultata-strely.md) | Core 11.12c: свип до результата, стрелы, предметы в стане, цена ниже ГМ-шопа, `//aibot add` (2026-12-11 ночь, квиз, ADR-0052) |
| 18zzo | [18zzo-aura-proklyatogo-mecha-vyklyuchena.md](architecture/18zzo-aura-proklyatogo-mecha-vyklyuchena.md) | Core 12.12: аура проклятого меча выключена настройкой (H20a–c, 2026-12-12, квиз, ADR-0053) |
| 18zzp | [18zzp-nagruzka-na-processor.md](architecture/18zzp-nagruzka-na-processor.md) | Core 12.12b: нагрузка на процессор — кэш полей дорог, индекс NPC, истории на 4B, 8B по желанию (2026-12-12, квиз, ADR-0054) |
| 18zzq | [18zzq-ohota-ne-kuchej-ruki.md](architecture/18zzq-ohota-ne-kuchej-ruki.md) | Core 12.12c: охота не кучей, руки держателя проклятого оружия, побег «куда вернёт», согласие = в клане (2026-12-12, квиз, ADR-0055) |
| 18zzr | [18zzr-svezhij-mir.md](architecture/18zzr-svezhij-mir.md) | Core 12.12d: «свежий мир» — квесты до конца, умения по оружию, пет первым, проклятый меч с земли (2026-12-12, квиз, ADR-0056) |
| 18zzs | [18zzs-akademiya-otmena-rejda-i.md](architecture/18zzs-akademiya-otmena-rejda-i.md) | Итерация 1 плана 12.12e: академия, отмена рейда и «другой РБ», семена и лоты, квесты не закрываются (2026-12-13, квиз, ADR-0058) |
| 18zzt | [18zzt-laboratoriya-i-zhurnal-kvestov.md](architecture/18zzt-laboratoriya-i-zhurnal-kvestov.md) | Итерация 2 плана 12.12e: лаборатория и журнал квестов, покрытие графа, стены и правки редактора, горячие точки (2026-12-13, квиз, ADR-0059) |
| 18zzu | [18zzu-dorogi-do-celej-i.md](architecture/18zzu-dorogi-do-celej-i.md) | Дороги до целей (E10) и очередь разборов смертей (2026-12-14, разбор прогона 13–14.12 и квиз, ADR-0061, ADR-0062) |
| 18zzv | [18zzv-kraft-d-i-c.md](architecture/18zzv-kraft-d-i-c.md) | Крафт D и C, выключатель ГМ-шопа, страница «Настройки сервера», товары Luxury Shop, целевой фарм, катакомбы пачкой (2026-12-14, квиз в четыре захода, ADR-0063) |
| 18zzw | [18zzw-bag-no-grade-zatochka.md](architecture/18zzw-bag-no-grade-zatochka.md) | Итерация А по шести пунктам 14.12: `//aibot dynamic`, баг No Grade, заточка с запасной, второй слот 4B (14.12 вечер, ADR-0066) |
| 18zzx | [18zzx-snachala-oruzhie-cel-krafta.md](architecture/18zzx-snachala-oruzhie-cel-krafta.md) | Сначала оружие, цель крафта с очередью, предел зон охоты; саммон-убийца, легенды, тик кланов (16.12, ADR-0074, ADR-0075) |
| 18zzy | [18zzy-c-grejd-iz-luxury.md](architecture/18zzy-c-grejd-iz-luxury.md) | C-грейд из Luxury Shop за кристаллы (16.12, ADR-0076) |
| 18zzz | [18zzz-devotion-boevym-magam-do.md](architecture/18zzz-devotion-boevym-magam-do.md) | Devotion боевым магам до C-грейда (16.12, ADR-0077) |
| 18zzza | [18zzza-okno-servera-hronika-spojl.md](architecture/18zzza-okno-servera-hronika-spojl.md) | Правки по прогону 17.12: окно сервера, хроника, спойл, рецепты — торговцу (17.12, ADR-0078) |
| 18zzzb | [18zzzb-ekonomika-soobscha.md](architecture/18zzzb-ekonomika-soobscha.md) | Экономика сообща: паритет рейтов, цель на грейд вперёд, строка ECONOMY (19.12, ADR-0083 – ADR-0085) |
| 18zzzc | [18zzzc-pervyj-vecher-novogo-mira.md](architecture/18zzzc-pervyj-vecher-novogo-mira.md) | Первый вечер нового мира: запись Семи Печатей, оружие красных, карма, толпа на квесте, бафы (19.12, ADR-0086) |
| 18zzzd | [18zzzd-gruppy-s-12-urovnya.md](architecture/18zzzd-gruppy-s-12-urovnya.md) | Группы с 12 уровня, клан с первой профессии, пустые кланы (19–20.12, ADR-0087, пакет П4) |
| 18zzze | [18zzze-klan-odevaet-svoih.md](architecture/18zzze-klan-odevaet-svoih.md) | Клан одевает своих: книга нужд, общий склад, очередь одевания, закупка из казны (20.12, ADR-0088, пакет П2) |
| 18zzzf | [18zzzf-sbor-rejda-mesto-zhivomu.md](architecture/18zzzf-sbor-rejda-mesto-zhivomu.md) | Правки по прогону 20.12: сбор рейда, место живому игроку, имена в чате, ассист по слову, Ultimate Defense, спутница с чистого листа (20.12, ADR-0089) |
| 18zzzg | [18zzzg-vtoroj-progon-20-12.md](architecture/18zzzg-vtoroj-progon-20-12.md) | Второй прогон 20.12: спутница под каждого хозяина, ассист участника пати, четыре правки рейда (20.12, ADR-0090) |
| 18zzzi | [18zzzi-model-u-kazhdogo-bota.md](architecture/18zzzi-model-u-kazhdogo-bota.md) | Модель у каждого бота, полное управление (21.12, ADR-0092) |
| 18zzzh | [18zzzh-nagruzka-razbor-rejdov-oblachnyj.md](architecture/18zzzh-nagruzka-razbor-rejdov-oblachnyj.md) | Нагрузка, разбор рейдов, облачный наставник (21.12, ADR-0091) |
| 18zzzj | [18zzzj-ruki-glaza-i-cikl.md](architecture/18zzzj-ruki-glaza-i-cikl.md) | Руки, глаза и цикл облачного бота (21.12, ADR-0093) |
| 18zzzk | [18zzzk-odin-razum-oblachnogo-bota.md](architecture/18zzzk-odin-razum-oblachnogo-bota.md) | Один разум облачного бота (21.12, ADR-0094) |
| 18zzzn | [18zzzn-rezhisser-scen.md](architecture/18zzzn-rezhisser-scen.md) | Режиссёр сцен (22.12, ADR-0097) |
| 18zzzm | [18zzzm-odin-otvet-na-prosbu.md](architecture/18zzzm-odin-otvet-na-prosbu.md) | Один ответ на просьбу, характер Claude, быстрый голос (21.12, ADR-0096) |
| 18zzzl | [18zzzl-oblachnyj-agent-so-svobodnymi.md](architecture/18zzzl-oblachnyj-agent-so-svobodnymi.md) | Облачный агент со свободными командами (21.12, ADR-0095) |
| 18zzzo | [18zzzo-kristally-gemy-mammony-svita.md](architecture/18zzzo-kristally-gemy-mammony-svita.md) | Кристаллы и гемы, Маммоны, катакомбы пачкой, бижа, свита боссов (23.12, ADR-0101) |
| 18zzzp | [18zzzp-spisok-kristallizacii-stranicej.md](architecture/18zzzp-spisok-kristallizacii-stranicej.md) | Список кристаллизации страницей, иконки вещей (24.12, ADR-0103) |
| 18zzzq | [18zzzq-stranica-rejting.md](architecture/18zzzq-stranica-rejting.md) | Страница «Рейтинг»: топы, статистика, история (24.12, ADR-0105, ADR-0110, ADR-0139) |
| 18zzzu | [18zzzu-pati-po-sile-vybor-moba-hodba.md](architecture/18zzzu-pati-po-sile-vybor-moba-hodba.md) | Пати по силе, выбор моба и ходьба «как у людей», Семь Печатей всегда открыты, спойл только гномам, доли классов (24.12, ADR-0108) |
| 18zzzv | [18zzzv-kraj-mira-otagr-i-sapporty.md](architecture/18zzzv-kraj-mira-otagr-i-sapporty.md) | Край мира, отагр монстра и уязвимые саппорты (25.12, ADR-0117) |
| 18zzzs | [18zzzs-devotion-vsem-magam-do-d.md](architecture/18zzzs-devotion-vsem-magam-do-d.md) | Devotion всем магам до D-сета (25.12, ADR-0112) |
| 18zzzr | [18zzzr-populyarnye-mesta-ohoty.md](architecture/18zzzr-populyarnye-mesta-ohoty.md) | Популярные места охоты (24.12, ADR-0109) |
| 18zzzt | [18zzzt-sostav-pati-na-spotah.md](architecture/18zzzt-sostav-pati-na-spotah.md) | Состав пати на спотах и её данные (25.12, ADR-0114) |
| 18zzzw | [18zzzw-sputniki-na-kvest-professii.md](architecture/18zzzw-sputniki-na-kvest-professii.md) | Спутники на квест второй профессии (25.12, ADR-0122) |
| 18zzzx | [18zzzx-pravki-po-progonu-obshchej-vetki.md](architecture/18zzzx-pravki-po-progonu-obshchej-vetki.md) | Правки по прогону общей ветки (25.12, ADR-0126) |
| 18zzzy | [18zzzy-kvesty-pri-vhode-i-zal-krumy.md](architecture/18zzzy-kvesty-pri-vhode-i-zal-krumy.md) | Квесты при входе бота и зал Cruma Tower (25.12, ADR-0127) |
| 18zzzza | [18zzzza-bystraya-okhota.md](architecture/18zzzza-bystraya-okhota.md) | Быстрая охота (25.12, ADR-0129) |
| 18zzzzb | [18zzzzb-ochered-k-mobu-kvesta.md](architecture/18zzzzb-ochered-k-mobu-kvesta.md) | Очередь к единственному мобу квеста (26.12, ADR-0131) |
| 18zzzzc | [18zzzzc-umeniya-na-ohote.md](architecture/18zzzzc-umeniya-na-ohote.md) | Умения на охоте и оверхит (26.12, ADR-0132) |
| 18zzzze | [18zzzze-ochered-putey.md](architecture/18zzzze-ochered-putey.md) | Очередь расчёта путей без затора (26.12, ADR-0136) |
| 18zzzzd | [18zzzzd-sapport-chya-gruppa-daleko.md](architecture/18zzzzd-sapport-chya-gruppa-daleko.md) | Саппорт, чья группа далеко (26.12, ADR-0133) |
| 18zzzzf | [18zzzzf-laboratoriya-rejdov.md](architecture/18zzzzf-laboratoriya-rejdov.md) | Лаборатория рейдов (27.12, ADR-0144) |
| 18zzzzg | [18zzzzg-laboratoriya-podzemelij.md](architecture/18zzzzg-laboratoriya-podzemelij.md) | Лаборатория подземелий (25.12, ADR-0143) |
| 18zzzzh | [18zzzzh-npc-bafer.md](architecture/18zzzzh-npc-bafer.md) | NPC-бафер со своей страницей (28.12, ADR-1004) |
| 18zzzzi | [18zzzzi-uchebnik-i-obhod-katakomb.md](architecture/18zzzzi-uchebnik-i-obhod-katakomb.md) | Учебник ботов и обход катакомб живыми ботами (28.12, ADR-1005) |
| 18zzzzj | [18zzzzj-otlozhennaya-zapis-pamyat-sostavov.md](architecture/18zzzzj-otlozhennaya-zapis-pamyat-sostavov.md) | Отложенная запись файлов, память составов, последний хил мага (28.12, ADR-1003, ADR-1005) |
| 18zzzzk | [18zzzzk-pohod-za-veschyu-ne-obryvaetsya.md](architecture/18zzzzk-pohod-za-veschyu-ne-obryvaetsya.md) | Поход за вещью не обрывается; заказ на добычу — главное дело (30.12, ADR-1006) |
| 18zzzzl | [18zzzzl-dobycha-gruppoy-i-zadaniya-klana.md](architecture/18zzzzl-dobycha-gruppoy-i-zadaniya-klana.md) | Добыча вещи группой и задания клана (30.12, ADR-1008) |
| 18zzzzm | [18zzzzm-rabota-gnomov.md](architecture/18zzzzm-rabota-gnomov.md) | Работа гномов (30.12, ADR-1009) |
| 18zzzzn | [18zzzzn-kvesty-na-retsepty-i-obmen.md](architecture/18zzzzn-kvesty-na-retsepty-i-obmen.md) | Квесты на рецепты, обмен и кристаллы (31.12, ADR-1010) |
| 18zzzzo | [18zzzzo-odetsya-na-x5.md](architecture/18zzzzo-odetsya-na-x5.md) | Одеться на x5 (01.01.2027, ADR-1011) |
| 19 | [19-launcher-okno-statusy-zapusk.md](architecture/19-launcher-okno-statusy-zapusk.md) | Лаунчер: окно, статусы, запуск мира и настройки (`launcher\app`, 2026-12-15, квизы, ADR-0079, ADR-0067 … ADR-0069, ADR-0100, ADR-2001, ADR-2002, ADR-2005, ADR-2008, ADR-2009, ADR-2011, ADR-2012, ADR-2013) |
| 19a | [19a-ostanovka-mira-so-stranicy.md](architecture/19a-ostanovka-mira-so-stranicy.md) | Остановка мира со страницы (26.12, ADR-2003) |
| 19b | [19b-launcher-okna-serverov-i-znachok-u-chasov.md](architecture/19b-launcher-okna-serverov-i-znachok-u-chasov.md) | Лаунчер: мир без чёрных окон, окна серверов и значок у часов (29.12, ADR-2013) |
| 19c | [19c-launcher-golos-prava-zagruzki-zaselenie.md](architecture/19c-launcher-golos-prava-zagruzki-zaselenie.md) | Лаунчер: голос, права администратора, остановка загрузок и заселение мира (29.12, ADR-2015, ADR-2016) |
| 19d | [19d-launcher-ustanovshchik.md](architecture/19d-launcher-ustanovshchik.md) | Лаунчер: установщик `setup.exe` и версии (30.12, ADR-2017, ADR-2018, ADR-2019) |
| 18zzzzp | [18zzzzp-petlya-aden-kolizej.md](architecture/18zzzzp-petlya-aden-kolizej.md) | Ловушки на приземлениях, каст и вход на ребро с середины (01.01.2027, ADR-1012) |
<!-- dev-docs:toc end -->
