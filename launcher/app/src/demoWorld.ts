// An invented live world for the look of the screens "Settings" and "Intelligence" (development only, demo.ts): the parts of the
// state and the answers to the actions, which change the parts as the server would. Every name is invented.
//   &world=empty - nothing is set up: no key, no guides, no companions; &world=old - a server without the newer parts;
//   &world=odd - a part of a shape the page cannot draw: the section breaks, the window does not.
//   &bots=1000 - so many bots more, for the speed of the list.
//   &action=slow | refused | unknown | rejected - what comes of every action; without it they work.
import type { Outcome } from "./authorSettings";
import type { AgentGuide, BotLine, CloudPart, Companion, Good, GuideState, Puppet, WorldAction, WorldAnswer, WorldParts } from "./worldState";

export interface DemoWorld {
	parts: () => WorldParts;
	act: (action: WorldAction) => Promise<WorldAnswer>;
}

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms));

const FIRST = ["Aldo", "Brin", "Cael", "Dorn", "Elva", "Farn", "Gild", "Hest", "Irna", "Jorm"];
const LAST = ["mar", "wyn", "dil", "rek", "sia", "thor"];
const CLASSES = ["Gladiator", "Hawkeye", "Bishop", "Warsmith", "Spellhowler", "Paladin", "Prophet", "Bounty Hunter", "Plains Walker", "Warlock"];

/** Sixty bots, two with the cloud model, one of them led by the mentor. */
function bots(empty: boolean): BotLine[] {
	return LAST.flatMap((last, tens) =>
		FIRST.map((first, ones): BotLine => {
			const index = tens * FIRST.length + ones;
			const cloud = !empty && index % 30 === 0;
			const dayTokens = cloud ? 184_300 - index * 1_100 : !empty && index % 13 === 5 ? 4_200 : 0;
			return {
				name: `${first}${last}`,
				level: 20 + ((index * 7) % 59),
				class: CLASSES[(index * 3) % CLASSES.length]!,
				cloud,
				led: cloud && index === 0,
				hourTokens: cloud ? Math.round(dayTokens / 9) : 0,
				hourUsd: cloud ? 0.031 : 0,
				dayTokens,
				dayUsd: Math.round(dayTokens * 0.0165) / 10_000,
				dayRequests: Math.round(dayTokens / 2_100),
			};
		}),
	);
}

/** `&bots=`: more bots with the local model, after the sixty. */
function crowd(count: number): BotLine[] {
	return Array.from({ length: Math.min(count, 5_000) }, (_, index) => ({
		name: `${FIRST[index % 10]}${LAST[index % 6]}${index}`,
		level: 1 + (index % 78),
		class: CLASSES[index % CLASSES.length]!,
		cloud: false,
		led: false,
		hourTokens: 0,
		hourUsd: 0,
		dayTokens: 0,
		dayUsd: 0,
		dayRequests: 0,
	}));
}

function cloud(empty: boolean): CloudPart {
	const nothing = { requests: 0, in: 0, out: 0, usd: 0 };
	return {
		ready: !empty,
		reason: empty ? "ключ облака не задан" : null,
		enabled: !empty,
		kind: "anthropic",
		url: "https://cloud.example",
		model: "demo-small",
		strongModel: "demo-large",
		effort: "low",
		timeoutSeconds: 60,
		strongMinutes: 10,
		keySet: !empty,
		price: { in: 1, out: 5, known: true },
		strongPrice: { in: 0, out: 0, known: false },
		priceNote: "цена demo-large неизвестна: лимит в долларах её не считает",
		limits: { tokensPerHour: 60_000, tokensPerDay: 600_000, usdPerDay: 1 },
		hour: empty ? nothing : { requests: 21, in: 46_100, out: 3_900, usd: 0.0656 },
		day: empty ? nothing : { requests: 164, in: 331_000, out: 27_400, usd: 1.0432 },
		usageBroken: false,
		pauseUntil: null,
		recent: empty
			? []
			: [
					{ time: "21:14:09", bot: "Aldomar", what: "TUTOR", model: "demo-small", in: 2_310, out: 190, ms: 2_140, result: "OK" },
					{ time: "21:12:40", bot: "Aldorek", what: "PLAYER TALK", model: "demo-small", in: 1_870, out: 96, ms: 1_320, result: "OK" },
					{ time: "21:02:11", bot: "-", what: "TEST", model: "demo-large", in: 0, out: 0, ms: 60_000, result: "нет ответа за 60 с" },
				],
		ini: {
			CloudEnabled: String(!empty),
			CloudKind: "anthropic",
			CloudUrl: "https://cloud.example",
			CloudModel: "demo-small",
			CloudStrongModel: "demo-large",
			CloudEffort: "low",
			CloudTimeoutSeconds: "60",
			CloudTokensPerHour: "60000",
			CloudTokensPerDay: "600000",
			CloudUsdPerDay: "1",
			CloudTutorUsdPerHour: "0.2",
			CloudTutorUsdPerDay: "0.5",
			CloudTutorDrives: "1",
			CloudTutorAll: "false",
			CloudAgent: "true",
			CloudAgentSteps: "60",
			CloudPriceIn: "0",
			CloudPriceOut: "0",
			CloudStrongPriceIn: "0",
			CloudStrongPriceOut: "0",
			CloudStrongMinutes: "10",
		},
	};
}

const STATE_WORDS: Record<GuideState, string> = {
	DRAFT: "черновик",
	TRIAL: "проверяют живые боты",
	READY: "ждёт твоего одобрения",
	APPROVED: "одобрен, по нему идут все",
	REJECTED: "отклонён",
};

function guides(): AgentGuide[] {
	const guide = (kind: AgentGuide["kind"], id: number, name: string, state: GuideState, more: Partial<AgentGuide>): AgentGuide => {
		return { kind, id, name, state, words: STATE_WORDS[state], passed: 0, failed: 0, tries: 1, lastFail: "", steps: [], ...more };
	};
	return [
		guide("quest", 9001, "The Lost Lantern", "READY", {
			text: "Фонарь лежит на втором этаже, к нему ведёт лестница с северной стороны.",
			steps: ["шаг 2: идти к лестнице с севера", "шаг 3: говорить со смотрителем ещё раз"],
			passed: 1,
			tries: 3,
		}),
		guide("quest", 9002, "A Letter to the Miller", "TRIAL", {
			text: "Мельник отдаёт письмо только ночью.",
			steps: ["шаг 1: ждать ночи"],
			failed: 1,
			lastFail: "Dornwyn: вышел срок",
		}),
		guide("raid", 9003, "Demo Raid Boss", "APPROVED", {
			text: "Дальние стоят вне ауры, лекари — за ними.",
			steps: ["дальние — не ближе 900"],
			passed: 4,
			failed: 1,
			tries: 5,
		}),
	];
}

function companions(): Companion[] {
	return [
		{ name: "Claude", owner: "Hero", serving: true, wait: false, online: true, main: true, temper: "" },
		{ name: "Irnasia", owner: "Hero", serving: true, wait: true, online: true, main: false, temper: "ворчун" },
		{ name: "Gildthor", owner: null, serving: false, wait: false, online: false, main: false, temper: "" },
	];
}

function puppets(): Puppet[] {
	return [
		{ name: "Town Guard", id: 9101, owner: "Hero", order: "follow", kind: "guard", temper: "служака" },
		{ name: "Demo Raid Boss", id: 9003, owner: "Hero", order: "attack", kind: "raid", temper: "" },
	];
}

/** A price of the owner is not lower than the one of reference; -1 - no price. */
function goods(): Good[] {
	const good = (id: number, name: string, ref: number, price: number | null, on = true): Good => {
		const auto = ref < 0 ? -1 : ref * 5;
		return { id, name, on, price, auto, ref, live: price ?? auto };
	};
	return [
		good(9201, "Demo Leather", 450, null),
		good(9202, "Demo Thread", 100, 750),
		good(9203, "Demo Steel", 2_400, null, false),
		good(9204, "Demo Recipe", -1, null),
	];
}

const PERIODS = ["Quest Event Initialization", "Competition (Quest Event)", "Quest Event Results", "Seal Validation"];

function partsOf(empty: boolean): WorldParts {
	return {
		cloud: cloud(empty),
		tutor: {
			on: !empty,
			reason: empty ? "облако не готово" : null,
			all: false,
			usdHour: empty ? 0 : 0.17,
			usdDay: empty ? 0 : 0.29,
			limitHour: 0.2,
			limitDay: 0.5,
			drives: empty ? [] : ["Aldomar"],
			journal: empty ? [] : ["21:14 Aldomar: застрял у ворот — обход через южную дорогу", "20:51 Aldorek: мало зелий — поход в город раньше"],
		},
		agent: {
			on: !empty,
			reason: empty ? "облако не готово" : null,
			steps: 60,
			now: empty ? [] : ["Квест 9004 «The Old Mill» - вопросов 12, 7 мин, персонажи: Qldemo (идёт к мельнице)"],
			guides: empty ? [] : guides(),
			queue: empty
				? []
				: [
						{ id: 9004, name: "The Old Mill", taken: 14, done: 0, dropped: 11, now: true },
						{ id: 9005, name: "Bread for the Garrison", taken: 9, done: 1, dropped: 6, now: false },
					],
			journal: empty ? [] : ["21:07 квест 9001: гайд готов", "20:40 рейд 9003: победа, 5-я попытка"],
		},
		modes: { powers: false },
		companions: empty ? [] : companions(),
		puppets: empty ? [] : puppets(),
		banter: {
			enabled: true,
			min: 3,
			max: 6,
			owners: empty ? [] : [{ owner: "Hero", running: false, last: 190, topic: "о последнем рейде", speakers: ["Claude", "Irnasia"], next: 75 }],
		},
		voice: empty
			? { helperSeenAgoSec: -1, queue: 0, lastHeard: null, lastHeardAgoSec: -1, lastTo: null, lastSaid: null }
			: { helperSeenAgoSec: 1, queue: 0, lastHeard: "Клод, подойди ко мне", lastHeardAgoSec: 95, lastTo: "Claude", lastSaid: "Иду." },
		local: { chatUrl: "http://127.0.0.1:8080", lifeUrl: "http://127.0.0.1:8081" },
		traders: { open: false, adenaRate: 10, error: null, goods: empty ? [] : goods() },
		signs: { period: 3, name: PERIODS[3]!, cycle: 4, minutes: 3_125, open: false, steps: 2, line: "Seal Validation, cycle 4", keeper: false },
		crystals: { file: "data\\aibots\\crystals.json", enabled: true, listed: empty ? 0 : 512, error: null, read: "20:31:05", orders: empty ? 0 : 1 },
		world: { stop: true, why: null, home: "C:\\L2SinglePlayer\\server\\game", phase: "up", kind: null, by: null, left: 0, players: 1 },
	};
}

const DONE: Outcome = { kind: "saved" };

function done(data: WorldAnswer["data"] = null, warning: string | null = null): WorldAnswer {
	return { outcome: DONE, warning, data };
}

function refused(text: string, data: WorldAnswer["data"] = null): WorldAnswer {
	return { outcome: { kind: "refused", text }, warning: null, data };
}

/** `valueOf` - a key of life.ini now: the shop and the keeper of the Seven Signs follow the settings. */
export function demoWorld(asked: URLSearchParams, valueOf: (key: string) => string | null): DemoWorld {
	const kind = asked.get("world");
	const how = asked.get("action");
	const parts = partsOf(kind === "empty");
	const list = [...bots(kind === "empty"), ...crowd(Number(asked.get("bots")) || 0)];
	const isTrue = (key: string) => valueOf(key)?.trim().toLowerCase() === "true";

	let keyFor = parts.cloud!.keySet ? parts.cloud!.url : null;

	const now = (): WorldParts => {
		const all: WorldParts = structuredClone(parts);
		if (kind === "odd") {
			Object.assign(all.cloud!, { recent: { count: 1 } });
		}
		all.traders!.open = !isTrue("GmShop");
		all.signs!.keeper = isTrue("SignsAlwaysOpen");
		if (kind === "old") {
			const { cloud, modes, companions, puppets, banter, voice, local } = all;
			return { cloud, modes, companions, puppets, banter, voice, local };
		}
		return all;
	};

	const cloudChanged = (): void => {
		const cloud = parts.cloud!;
		cloud.enabled = cloud.ini!.CloudEnabled === "true";
		cloud.kind = cloud.ini!.CloudKind;
		cloud.url = cloud.ini!.CloudUrl;
		cloud.model = cloud.ini!.CloudModel;
		cloud.strongModel = cloud.ini!.CloudStrongModel;
		cloud.keySet = keyFor !== null && keyFor === cloud.url;
		cloud.keyReason = keyFor !== null && !cloud.keySet ? `ключ сохранён для другого адреса (${keyFor})` : null;
		cloud.reason = !cloud.enabled ? "облако выключено" : !cloud.keySet ? "ключ облака не задан" : null;
		cloud.ready = cloud.reason === null;
		parts.tutor!.all = cloud.ini!.CloudTutorAll === "true";
	};

	const trade = (action: Extract<WorldAction, { kind: "trader" }>): WorldAnswer => {
		const goods = parts.traders!.goods!;
		const good = goods.find((one) => one.id === action.id);
		if (action.op === "add") {
			if (good) {
				return refused("этот товар уже в списке");
			}
			const price = action.price ? Number(action.price) : null;
			goods.push({ id: action.id, name: `Demo Item ${action.id}`, on: true, price, auto: 500, ref: 100, live: price ?? 500 });
		} else if (!good) {
			return refused("такого товара нет");
		} else if (action.op === "remove") {
			goods.splice(goods.indexOf(good), 1);
		} else if (action.op === "price") {
			if (Number(action.price) < (good.ref ?? 0)) {
				return refused(`цена ниже справочной (${good.ref})`);
			}
			good.price = Number(action.price);
			good.live = good.price;
		} else if (action.op === "auto") {
			good.price = null;
			good.live = good.auto;
		} else {
			good.on = action.op === "on";
		}
		return done({ traders: now().traders });
	};

	const toPeriod = (period: number): WorldAnswer => {
		const signs = parts.signs!;
		signs.cycle = signs.cycle! + (period === 0 ? 1 : 0);
		Object.assign(signs, { period, name: PERIODS[period]!, minutes: period === 1 || period === 3 ? 10_065 : 15, open: period === 1, steps: (5 - period) % 4 });
		return done({ signs: now().signs });
	};

	const run = (action: WorldAction): WorldAnswer => {
		switch (action.kind) {
			case "bots": {
				const clouds = list.filter((bot) => bot.cloud).length;
				return done({ clouds, bots: structuredClone(list), restTokens: kind === "empty" ? 0 : 1_250, restUsd: kind === "empty" ? 0 : 0.0021 });
			}
			case "botCloud":
			case "botLead": {
				const bot = list.find((one) => one.name === action.name);
				if (!bot) {
					return refused(`бота ${action.name} нет`);
				}
				if (action.kind === "botCloud") {
					bot.cloud = action.cloud;
					bot.led = bot.led === true && action.cloud;
				} else {
					if (action.lead && !bot.cloud) {
						return refused("вести можно только бота с облачной моделью");
					}
					bot.led = action.lead;
				}
				parts.tutor!.drives = list.filter((one) => one.led).map((one) => one.name);
				return done();
			}
			case "botsLocal":
				for (const bot of list) {
					bot.cloud = false;
					bot.led = false;
				}
				parts.tutor!.drives = [];
				return done();
			case "cloudSettings":
				Object.assign(parts.cloud!.ini!, action.values);
				cloudChanged();
				return done();
			case "cloudKey":
			case "cloudKeyClear":
				keyFor = action.kind === "cloudKey" ? parts.cloud!.ini!.CloudUrl! : null;
				cloudChanged();
				return done();
			case "cloudTest": {
				const { ready, reason, model, strongModel } = parts.cloud!;
				const line = ready ? `OK: ${action.strong ? strongModel : model} ответила за 1,4 с` : `Не готово: ${reason}`;
				return ready ? done({ line }) : refused(line, { line });
			}
			case "cloudModels":
				return parts.cloud!.keySet ? done({ models: ["demo-small", "demo-medium", "demo-large"] }) : refused("ключ облака не задан");
			case "usageReset":
				parts.cloud!.hour = { requests: 0, in: 0, out: 0, usd: 0 };
				parts.cloud!.day = { requests: 0, in: 0, out: 0, usd: 0 };
				parts.cloud!.usageBroken = false;
				for (const bot of list) {
					Object.assign(bot, { hourTokens: 0, hourUsd: 0, dayTokens: 0, dayUsd: 0, dayRequests: 0 });
				}
				return done();
			case "powers":
				parts.modes!.powers = action.on;
				return done({ powers: action.on });
			case "companionRelease": {
				const one = parts.companions!.find(({ name }) => name === action.name);
				if (!one?.serving) {
					return refused(`${action.name} никому не служит`);
				}
				Object.assign(one, { owner: null, serving: false, wait: false });
				return done();
			}
			case "puppetRelease": {
				const all = parts.puppets!;
				const index = all.findIndex(({ name, owner }) => name === action.name && owner === action.owner);
				if (index < 0) {
					return refused(`${action.name}: такого «оживлённого» нет`);
				}
				all.splice(index, 1);
				return done();
			}
			case "agent": {
				const agent = parts.agent!;
				if (action.act === "quest") {
					if (!agent.queue!.some(({ id }) => id === action.id)) {
						agent.queue!.push({ id: action.id, name: `Demo Quest ${action.id}`, taken: 0, done: 0, dropped: 0, now: false });
					}
					return done();
				}
				const guide = agent.guides!.find(({ id, kind }) => id === action.id && kind === (action.guide ?? "quest"));
				if (!guide) {
					return refused("такого гайда нет");
				}
				const state = ({ approve: "APPROVED", reject: "REJECTED", again: "DRAFT" } as const)[action.act];
				Object.assign(guide, { state, words: STATE_WORDS[state] });
				return done();
			}
			case "trader":
				return trade(action);
			case "signsOpen":
				return parts.signs!.open ? refused("запись уже открыта") : toPeriod(1);
			case "signsNext":
				return now().signs!.keeper ? refused("включено «Запись Семи Печатей открыта всегда»") : toPeriod((parts.signs!.period! + 1) % 4);
			case "crystalsReload":
				return done({ crystals: now().crystals }, kind === "empty" ? "crystals.json: строка 3 не читается, действует прежний список" : null);
		}
	};

	const act = async (action: WorldAction): Promise<WorldAnswer> => {
		const long = action.kind === "cloudTest" || action.kind === "cloudModels";
		await pause(how === "slow" ? 8_000 : long ? 2_500 : 500);
		switch (how) {
			case "refused":
				return refused("демо: сервер отказал");
			case "unknown":
				return { outcome: { kind: "unknown" }, warning: null, data: null };
			case "rejected":
				throw "notAnAction";
			default:
				return run(action);
		}
	};
	return { parts: now, act };
}
