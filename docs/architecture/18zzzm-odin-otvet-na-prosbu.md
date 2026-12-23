## 18zzzm. Один ответ на просьбу, характер Claude, быстрый голос (21.12, ADR-0096)

| Часть | Где | Что делает |
|---|---|---|
| Доклад об итоге | `AiBotManager.ask` (`spoke`), `AiHands.seen / SEEN` | бот ответил, дело удалось и видно глазами — доклада нет; иначе `AiLlm.requestReport(…, quiet, …)`: у спутницы — только новое, иначе пусто |
| Слово по дороге | `AiHands.onTheWay` (8 с), `AiAgent.WAY_EVERY_MS` | дело кончилось раньше — говорится только итог |
| Ведущий рядом с хозяином | `AiTutorDrive.heard / answered / mayRemark` | просьба уже исполнена; `TALK_MS` 60 с, своё слово — раз в `OWN_WORD_MS` 3 мин |
| Характер | `kb\tempers.json` `claude` {`prompt`, `mat`, `ack`} → `AiTemper.claudeBlock / claudeAck / plain` | первым в `AiLlm.persona`; по `CLAUDE_HEAD` — свои правила речи (`AiLlm.rules`, `RULES_OWN`, `MIND_OWN`); `AiLlm.brief` не режет; `AiPersona.chatPersona(…, plain)` — без народа, девиза, саги; `AiSocial` не зовёт `AiSpeech` |
| Сила без модели | `AiCompanionOrders.spoken` | удалась — фраза `ack`; неудача или вопрос — как было |
| Пауза | `AiBotManager.TALK_PAUSE_MS` 50 мс | спутник хозяину (`AiModels.loyal`), остальные «печатают» по-прежнему |
| Движки голоса | `src\voice\VoiceEngine.java` | `Piper` — запущенные `piper.exe` на голос и темп (до 3; конец реплики — строка `Real-time factor` в его журнале, она только считается); `raise` — приоритет «выше среднего» |
| Распознавание | `VoiceNet.Whisper.audioCtx`, `VoiceNet.echo` | окно по длине фразы (512–1 500), `temperature_inc` 0,4; вернулась подсказка — повтор без неё |
| `voice.ini` | `VoiceHelper.ensureIni`, `Format = 2` | старые умолчания `SettleMs` 1500 и `WhisperThreads` 4 → 100 и 6, один раз; свои значения остаются |
