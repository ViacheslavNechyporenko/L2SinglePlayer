// `npm test`: node runs TypeScript itself and has the test runner built in, no package is needed.
import assert from "node:assert/strict";
import { afterEach, beforeEach, mock, test } from "node:test";
import { Answers, FOCUS_PAUSE_MS, JOB_POLL_MS, LOADING_POLL_MS, mayLook, pauseAfter, POLL_MS, Rechecker, SLEEP_POLL_MS, type Loading } from "../src/schedule.ts";

/** How long a check takes here. */
const CHECK_MS = 100;

let seen = true;
let pause = POLL_MS;
let world: Loading["verdict"]["world"] = "ready";
/** "loud@0", "quiet@10100": what started and when. */
let started: string[] = [];
let atOnce = 0;
let worst = 0;
let rechecker: Rechecker;

/** Moves the clock in small steps and lets the promises run in between. */
async function wait(ms: number): Promise<void> {
	for (let passed = 0; passed < ms; passed += 50) {
		mock.timers.tick(50);
		await Promise.resolve();
		await Promise.resolve();
		await Promise.resolve();
	}
}

beforeEach(() => {
	mock.timers.enable({ apis: ["setTimeout", "Date"], now: 0 });
	seen = true;
	pause = POLL_MS;
	world = "ready";
	started = [];
	atOnce = 0;
	worst = 0;
	rechecker = new Rechecker({
		check: (quiet) => {
			started.push(`${quiet ? "quiet" : "loud"}@${Date.now()}`);
			worst = Math.max(worst, ++atOnce);
			return new Promise((done) =>
				setTimeout(() => {
					atOnce--;
					done();
				}, CHECK_MS),
			);
		},
		wanted: () => mayLook(seen, { verdict: { world } }),
		pause: () => pause,
		now: () => Date.now(),
	});
});

afterEach(() => {
	assert.ok(worst <= 1, "two checks at once");
	rechecker.stop();
	mock.timers.reset();
});

test("a loud start, then quiet checks every 10 seconds", async () => {
	rechecker.press();
	await wait(2 * POLL_MS + 1000);
	assert.deepEqual(started, ["loud@0", "quiet@10100", "quiet@20200"]);
});

test("no checks while the window is not seen, and they go on when it is", async () => {
	rechecker.press();
	await wait(1000);
	seen = false;
	await wait(5 * POLL_MS);
	assert.deepEqual(started, ["loud@0"]);
	seen = true;
	rechecker.shown();
	await wait(1000);
	assert.deepEqual(started, ["loud@0", "quiet@51000"]);
});

test("the focus after the pause checks at once", async () => {
	rechecker.press();
	await wait(FOCUS_PAUSE_MS);
	rechecker.focus();
	await wait(1000);
	assert.deepEqual(started, ["loud@0", "quiet@5000"]);
});

test("the focus before the pause is put off, not lost", async () => {
	rechecker.press();
	await wait(1000);
	rechecker.focus();
	rechecker.focus();
	await wait(FOCUS_PAUSE_MS);
	assert.deepEqual(started, ["loud@0", "quiet@5000"]);
});

test("the focus during a check is not lost either", async () => {
	rechecker.press();
	await wait(50);
	rechecker.focus();
	await wait(FOCUS_PAUSE_MS + 1000);
	assert.deepEqual(started, ["loud@0", "quiet@5000"]);
});

test("the button works at any time; during a quiet check a loud one follows", async () => {
	rechecker.press();
	await wait(POLL_MS + CHECK_MS);
	assert.deepEqual(started, ["loud@0", "quiet@10100"]);
	rechecker.press();
	rechecker.press();
	await wait(1000);
	assert.deepEqual(started, ["loud@0", "quiet@10100", "loud@10200"]);
	rechecker.press();
	await wait(50);
	assert.equal(started.length, 4);
});

test("nothing is asked after stop", async () => {
	rechecker.press();
	await wait(50);
	rechecker.stop();
	await wait(3 * POLL_MS);
	assert.deepEqual(started, ["loud@0"]);
});

test("every 3 seconds while something loads, then every 10 again", async () => {
	assert.equal(LOADING_POLL_MS, 3000);
	pause = LOADING_POLL_MS;
	rechecker.press();
	await wait(2 * LOADING_POLL_MS + 1000);
	assert.deepEqual(started, ["loud@0", "quiet@3100", "quiet@6200"]);
	pause = POLL_MS;
	await wait(POLL_MS + LOADING_POLL_MS);
	assert.deepEqual(started, ["loud@0", "quiet@3100", "quiet@6200", "quiet@9300", "quiet@19400"]);
});

test("after a start the next check does not wait for the old pause", async () => {
	rechecker.press();
	await wait(1000);
	pause = LOADING_POLL_MS;
	rechecker.answered();
	await wait(LOADING_POLL_MS);
	assert.deepEqual(started, ["loud@0", "quiet@4000"]);
});

test("what counts as loading", () => {
	const state = (world: Loading["verdict"]["world"], changes: Partial<Record<keyof Loading["running"], "starting" | "silent">> = {}) => {
		const service = (name: keyof Loading["running"]) => ({ activity: changes[name] ?? "stopped", port: 1, occupiedBy: null, installed: true });
		const running = {
			gameServer: service("gameServer"),
			loginServer: service("loginServer"),
			chatModel: service("chatModel"),
			memoryModel: service("memoryModel"),
			database: { activity: "running", processes: [], ports: null, local: null },
		};
		return { verdict: { world }, running } as Loading;
	};
	assert.equal(pauseAfter(null), POLL_MS);
	assert.equal(pauseAfter(state("ready")), POLL_MS);
	assert.equal(pauseAfter(state("running", { chatModel: "silent" })), POLL_MS);
	// Just started: no process yet.
	assert.equal(pauseAfter(state("starting")), LOADING_POLL_MS);
	assert.equal(pauseAfter(state("stopping")), LOADING_POLL_MS);
	assert.equal(pauseAfter(state("databaseBusy")), LOADING_POLL_MS);
	assert.equal(pauseAfter(state("updating")), POLL_MS);
	for (const name of ["gameServer", "loginServer", "chatModel", "memoryModel"] as const) {
		assert.equal(pauseAfter(state("running", { [name]: "starting" })), LOADING_POLL_MS, name);
	}
	assert.equal(pauseAfter(state("restarting")), LOADING_POLL_MS);
	// Every second while the world is put to sleep or restarted, by whomever; a world that only can be is looked at as usual.
	assert.equal(pauseAfter({ ...state("stopping"), sleep: { stage: "saving", busy: true } }), SLEEP_POLL_MS);
	assert.equal(pauseAfter({ ...state("running"), sleep: { stage: "countdown", busy: false } }), SLEEP_POLL_MS);
	assert.equal(pauseAfter({ ...state("running"), sleep: { stage: "idle", busy: false } }), POLL_MS);
	assert.equal(pauseAfter({ ...state("ready"), sleep: null }), POLL_MS);
	// Windows asks the player: his answer is waited for.
	const entry = (kind: string) => pauseAfter({ ...state("ready"), client: { entry: { kind } } });
	assert.deepEqual([entry("asking"), entry("slow"), entry("open"), entry("refused")], [LOADING_POLL_MS, LOADING_POLL_MS, POLL_MS, POLL_MS]);
	// So is the end of the step in his folder.
	const folder = (work: string | null) => pauseAfter({ ...state("ready"), client: { entry: { kind: "open" }, work } });
	assert.deepEqual([folder("taking"), folder("returning"), folder(null)], [LOADING_POLL_MS, LOADING_POLL_MS, POLL_MS]);
	// Every second while the server is set up or updated; nobody sees the percent of a hidden window.
	const works = { ...state("installing"), setup: { job: { background: false } } };
	assert.equal(JOB_POLL_MS, 1000);
	assert.equal(pauseAfter(works), JOB_POLL_MS);
	assert.equal(pauseAfter(works, false), LOADING_POLL_MS);
	assert.equal(pauseAfter({ ...state("updating"), setup: { job: null } }), POLL_MS);
	// The bot AI model comes beside the game: seldom, and the countdown of the world still shows its seconds.
	const beside = { ...state("running"), setup: { job: { background: true } } };
	assert.deepEqual([pauseAfter(beside), pauseAfter(beside, false)], [LOADING_POLL_MS, LOADING_POLL_MS]);
	assert.equal(pauseAfter({ ...beside, sleep: { stage: "countdown", busy: true } }), SLEEP_POLL_MS);
	// The player has pressed and waits for it: a download is being stopped, the rights are being changed.
	assert.equal(pauseAfter({ ...beside, setup: { job: { background: true, stopping: true } } }), JOB_POLL_MS);
	assert.equal(pauseAfter({ ...state("ready"), admins: { work: { kind: "list" } } }), JOB_POLL_MS);
	assert.equal(pauseAfter({ ...state("ready"), admins: { work: null } }), POLL_MS);
	// Windows asks about the voice, or it is being got ready.
	const voice = (kind: string) => pauseAfter({ ...state("ready"), voice: { helper: { kind } } });
	assert.deepEqual([voice("asking"), voice("works"), voice("off")], [LOADING_POLL_MS, POLL_MS, POLL_MS]);
});

test("the end of the setup is seen behind the back of the player too", () => {
	const works = { verdict: { world: "installing" as const }, setup: { job: { background: false } } };
	assert.equal(mayLook(false, works), true);
	assert.equal(mayLook(false, { ...works, setup: { job: null } }), false);
	assert.equal(mayLook(false, { ...works, setup: null }), false);
});

/** An answer given by hand. */
function later<T>() {
	let give!: (value: T) => void;
	let refuse!: (error: unknown) => void;
	const promise = new Promise<T>((yes, no) => {
		give = yes;
		refuse = no;
	});
	return { ask: () => promise, give, refuse };
}

test("an old answer does not overwrite the answer of a start", async () => {
	const answers = new Answers<string>();
	const old = later<string>();
	const between = later<string>();
	const command = later<string>();
	const oldCheck = answers.ofCheck(old.ask);
	const start = answers.ofCommand(command.ask);
	// Asked after the press, but the core may look before it starts anything.
	const checkBetween = answers.ofCheck(between.ask);
	command.give("starting");
	assert.equal(await start, "starting");
	old.give("ready");
	between.give("ready");
	assert.equal(await oldCheck, null);
	assert.equal(await checkBetween, null);
	assert.equal(await answers.ofCheck(async () => "running"), "running");
});

test("an old answer during a start is out of date too, and a start that failed closes nothing", async () => {
	const answers = new Answers<string>();
	const old = later<string>();
	const command = later<string>();
	const oldCheck = answers.ofCheck(old.ask);
	const start = answers.ofCommand(command.ask);
	old.give("ready");
	assert.equal(await oldCheck, null);
	command.refuse(new Error("no"));
	await assert.rejects(start, /no/);
	assert.equal(await answers.ofCheck(async () => "ready"), "ready");
});

test("a world that wakes is looked at behind the back of the player too, until it has woken", async () => {
	world = "starting";
	pause = LOADING_POLL_MS;
	rechecker.press();
	await wait(1000);
	seen = false;
	await wait(2 * LOADING_POLL_MS);
	assert.deepEqual(started, ["loud@0", "quiet@3100", "quiet@6200"]);
	world = "running";
	pause = POLL_MS;
	await wait(5 * POLL_MS);
	// The check that was planned finds the window hidden and nothing to wait for.
	assert.deepEqual(started, ["loud@0", "quiet@3100", "quiet@6200"]);
	seen = true;
	rechecker.shown();
	await wait(1000);
	assert.equal(started.length, 4);
});

test("a hidden window looks at no other world", () => {
	assert.equal(mayLook(false, null), false);
	assert.equal(mayLook(true, null), true);
	for (const one of ["running", "stopping", "ready", "playable", "updating", "databaseBusy", "databaseLost", "gameStopped", "unknown", "blocked"] as const) {
		assert.equal(mayLook(false, { verdict: { world: one } }), false, one);
	}
	assert.equal(mayLook(false, { verdict: { world: "starting" } }), true);
});
