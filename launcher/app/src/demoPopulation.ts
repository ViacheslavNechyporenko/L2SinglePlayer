// Invented states of the bots that settle the world, for demo.ts (development only): ?demo=botsEmpty | botsUnknown | botsOldBuild |
// botsOrdered | botsWaits | botsWaitsAsleep | botsGoes | botsGoesAsleep | botsGoesGm | botsStopping | botsSettled | botsSettledMost |
// botsSettledOld | botsStopped | botsMore | botsMoreAsleep | botsMoreGoes | botsMoreGoesAsleep | botsOrdering | botsRefused | botsLate |
// botsChanged | botsOdd | botsLocked | botsLittle | botsMany | botsFresh | botsFreshLittle | botsBroken | botsNotPlaced. The buttons work too:
// the server "takes" an order in two seconds.
import { AWAKE, ASLEEP, FRESH, INSTALLED, SETUP_READY, stages, type SetupDemo } from "./demoSetup";
import type { PopulationView, Waves } from "./population";
import type { Command, ProjectState, StepFailure } from "./project";

const EMPTY: PopulationView = { state: { kind: "empty" }, adds: true, there: 0, above: 0, refused: null, most: 390, work: null, failure: null, locked: null };
const USUAL: Waves = { bots: 60, first: 15, wave: 4, pause: 7 };
const OWN: Waves = { bots: 100, first: 0, wave: 10, pause: 20 };
const HOUR = 3_600_000;
const MORE: Waves = { bots: 150, first: 15, wave: 6, pause: 5 };
const goes = (ours: boolean): Partial<PopulationView> => ({ state: { kind: "goes", created: 17, all: 60, end: Date.now() + 1.7 * HOUR, ours }, there: 17, above: ours ? 60 : 17 });
const settled = (bots: number): Partial<PopulationView> => ({ state: { kind: "settled", bots }, there: bots, above: bots });
const step39 = (why: string): StepFailure => ({ kind: "failed", details: `SETUP 39 FAILED: ${why}` });

const awake = (population: Partial<PopulationView>): SetupDemo => ({ setup: SETUP_READY, verdict: AWAKE, parts: "works", population });
const asleep = (population: Partial<PopulationView>): SetupDemo => ({ setup: SETUP_READY, verdict: ASLEEP, population });
const fresh = (population: Partial<PopulationView>): SetupDemo => ({
	setup: { ...SETUP_READY, install: FRESH },
	verdict: { ...ASLEEP, world: "blocked", ready: false, clientReady: false, action: "install", blocking: ["core", "database", "bots"], partsReady: 0 },
	parts: "none",
	population: { locked: "notInstalled", ...population },
});

export const POPULATION_DEMOS: Record<string, SetupDemo> = {
	botsEmpty: awake({}),
	botsUnknown: asleep({ state: { kind: "unknown" } }),
	botsOldBuild: awake({ state: { kind: "oldBuild" } }),
	botsOrdered: awake({ state: { kind: "ordered", order: USUAL, goes: false } }),
	botsWaits: awake({ state: { kind: "waiting", order: USUAL } }),
	/** Numbers of the player. */
	botsWaitsAsleep: asleep({ state: { kind: "waiting", order: OWN } }),
	botsGoes: awake(goes(true)),
	botsGoesAsleep: asleep(goes(true)),
	botsGoesGm: awake(goes(false)),
	botsStopping: awake({ state: { kind: "stopping" } }),
	botsSettled: awake(settled(60)),
	/** The memory carries no more: the window says what to do. */
	botsSettledMost: awake({ ...settled(150), most: 150 }),
	/** The server is of a build that cannot add to them: nothing is said. */
	botsSettledOld: awake({ ...settled(60), adds: false }),
	/** Stopped halfway. */
	botsStopped: awake({ ...settled(17), most: 150 }),
	botsMore: awake({ ...settled(60), state: { kind: "ordered", order: MORE, goes: false } }),
	botsMoreAsleep: asleep({ ...settled(60), state: { kind: "ordered", order: MORE, goes: false } }),
	/** More of them were ordered while those of the last order still come. */
	botsMoreGoes: awake({ ...goes(true), state: { kind: "ordered", order: MORE, goes: true } }),
	botsMoreGoesAsleep: asleep({ ...goes(true), state: { kind: "ordered", order: MORE, goes: true } }),
	botsOrdering: awake({ work: "order" }),
	botsRefused: awake({ refused: "numbers" }),
	botsLate: awake({ ...goes(true), adds: false, refused: "late" }),
	botsChanged: asleep({ failure: step39("the world is being changed") }),
	/** The launcher has no words of its own for this. */
	botsOdd: asleep({ failure: step39("something nobody has thought of") }),
	botsLocked: asleep({ locked: "updating" }),
	botsLittle: awake({ most: 30 }),
	/** 10 GB: all the numbers can be chosen. */
	botsMany: awake({ most: 510 }),
	/** 6 GB on a computer with 16 GB and more, 4 GB on a weaker one. */
	botsFresh: fresh({ most: 270 }),
	botsFreshLittle: fresh({ most: 150 }),
	/** The launcher was closed before the installation came to the bots: "Continue" orders the same ones. */
	botsBroken: {
		...fresh({ most: 270 }),
		setup: {
			...SETUP_READY,
			install: FRESH,
			last: {
				kind: "install",
				result: { kind: "broken", stage: "core" },
				also: [],
				population: OWN,
				stages: stages(["core", "waiting", null], ["database", "waiting", null], ["schema", "waiting", null], ["bots", "waiting", null], ["population", "waiting", null]),
				seconds: 61,
			},
		},
	},
	/** All the rest of the server is in place. The core tells of it twice: for Home, and with the end of the installation. */
	botsNotPlaced: {
		...asleep({ failure: step39("the bots are of an older build") }),
		setup: {
			...SETUP_READY,
			last: {
				kind: "install",
				result: { kind: "done", changed: true },
				also: [{ stage: "population", failure: step39("the bots are of an older build") }],
				population: null,
				stages: [...INSTALLED, ...stages(["population", "failed", 2])],
				seconds: 553,
			},
		},
	},
};

/** The bots of a demo of the setup: a world of the old demos is settled already. */
export function populationOf({ setup, parts, population }: Pick<SetupDemo, "setup" | "parts" | "population">): PopulationView {
	const world = parts === "none" ? {} : settled(60);
	const locked = setup.job && !setup.job.background ? "updating" : parts === "none" ? "notInstalled" : null;
	return { ...EMPTY, ...(population ? {} : world), locked, ...population };
}

type Loader = (command: Command) => Promise<ProjectState>;

/** What a button about these bots brings; null - the command is not about them. */
export function demoPopulation(command: Command, args: Record<string, unknown> | undefined, now: ProjectState): { next: Loader; failure: null } | null {
	const { population, verdict } = now;
	if (!population || (command !== "order_population" && command !== "cancel_population")) {
		return null;
	}
	const orders = command === "order_population";
	const from = Date.now();
	const awakeNow = verdict.world === "running";
	const { state, there } = population;
	const order = args as unknown as Waves;
	const comes = state.kind === "goes" || (state.kind === "ordered" && state.goes);
	const rest: Partial<PopulationView> = there > 0 ? settled(there) : { state: { kind: "empty" } };
	const placed: Partial<PopulationView> = orders ? { state: { kind: "ordered", order, goes: comes } } : comes ? { state: { kind: "stopping" } } : rest;
	const begun = (): Partial<PopulationView> => there > 0 ? { state: { kind: "goes", created: there, all: order.bots, end: from + HOUR, ours: true }, above: order.bots } : { state: { kind: "waiting", order } };
	const taken = orders ? begun() : rest;
	const plain = { ...population, refused: null, failure: null, work: null };
	const next: Loader = async () => {
		const passed = Date.now() - from;
		const view: PopulationView = passed < 1200 ? { ...plain, state, work: orders ? "order" : "cancel" } : passed < 3200 || !awakeNow ? { ...plain, ...placed } : { ...plain, ...taken };
		return { ...now, population: view };
	};
	return { next, failure: null };
}
