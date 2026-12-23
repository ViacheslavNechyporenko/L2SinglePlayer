## 18zzzn. Режиссёр сцен (22.12, ADR-0097)

Просьба хозяина служащей спутнице на облаке в режиме сил, которую ведёт облачный агент (18zzzl) на сильной модели. Агент в фоне не нужен:
`CloudTutorDrives = 0` и `CloudTutorAll = false` — своих дел он не начинает, просьба идёт путём `AiAgent.request`.

| Часть | Где | Что делает |
|---|---|---|
| Вход через модель | `AiDirector.RULE` в `AiLlm.agent` | добавляется к подсказке пользователя при `powers && hands && AiCloud.agentOn()`: нет одной точной силы — `hands`; отказ «не умею» запрещён |
| Вход кодом | `AiDirector.door` в `AiBotManager.ask` | первое значимое слово «сцена» / «режиссёр» (транслит, `scene`, `director`) — `AiHands.start` без модели разговора; право — `AiCompanion.powersFor` по исходной строке |
| Сильная модель | `AiAgent.Request._director`, `strong()` | право на силы при старте — сильная модель с первого вопроса |
| Задача | `AiDirector.HEAD` в `Request.head()` | как ставить сцену, команда `actor`, одно «да», уборка |
| Актёры | команда `actor` (`AiAgentRun`) → `AiPuppet.actor` → `AiPuppetScene.actor` | attack, skill, say, go, peace и акты «оживлённого» (come, follow, stay, guard, emote, home); названный NPC или моб рядом берётся в «оживлённые» (пределы `AiPuppetTalk.limit`) |
| Цель сцены | `AiPuppet.Puppet.scene`, `AiPuppetBrain.stranger` | `c == p.scene` проходит замок стороны; замок `realEpic` стоит раньше; `Puppet.set` сбрасывает |
| Одно «да» | `AiDirector.begin / needYes / heard / approved / end` | держит: `AiAgentGm.gm` (право OWNER), опасную силу (`AiAgentRun.other`, флаг каталога), удар актёра по игроку или боту; «да» хозяина — в `AiAgent.hears`; `AiCompanionService.powerStep` свой вопрос при одобренной сцене не задаёт |
| Пет по имени | `AiPowersBody.byName` | `Summon` в радиусе раньше `Npc` |
| «Наколдуй … баф» | `AiPowersQuick.parse` | корень `create` и слово «баф…» в строке — приказ `buff` |
| Сила `signs` | `kb\powers.json`, `AiPowersWorld.builtin` | `AiSigns.openRegistration`; опасная |

Закрыто, как раньше: `GrandBoss`, персонажи лабораторий, не названный хозяином живой игрок, `AiPowers.NEVER`, три замка сил. Харнесс — `tools\director_test`.
