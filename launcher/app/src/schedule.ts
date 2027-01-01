// When the launcher looks again: by the button, and quietly - when the window gets the focus back and every 10 seconds while it
// is seen, every 3 while something loads, every second while the world is put to sleep or restarted and while the server is set up or
// updated. Behind the back of the player it looks only at a world that wakes and at that work, every 3 seconds. Never two checks at
// once. And which answer counts when a check and a start overlap.
// No DOM and no React here: tests\schedule.test.ts runs it on a clock of its own.
import type { ProjectState, Setup, Sleep } from "./project";

/** Between a check and the next quiet one. */
export const POLL_MS = 10_000;
/** The same while the world wakes or falls asleep, a language model loads or the database of the folder is busy: the player waits
 * for it. */
export const LOADING_POLL_MS = 3_000;
/** The same while the world is put to sleep or restarted: the seconds of the countdown are seen. */
export const SLEEP_POLL_MS = 1_000;
/** The same while the server is set up or updated: the percent goes. */
export const JOB_POLL_MS = 1_000;
/** The focus starts a new check not sooner than this after the last start. */
export const FOCUS_PAUSE_MS = 5_000;

export interface Options {
	/** quiet - without "Checking…" on the page. Never rejects. */
	check: (quiet: boolean) => Promise<void>;
	/** Whether a quiet check is of use now: mayLook. */
	wanted: () => boolean;
	/** Until the next quiet check, by the last answer. */
	pause?: () => number;
	now?: () => number;
}

/** What the pause depends on. */
export type Loading = Pick<ProjectState, "running"> & { verdict: Pick<ProjectState["verdict"], "world"> } & {
	sleep?: Pick<Sleep, "stage" | "busy"> | null;
	/** `job` - only whether there is one, whether the game goes on beside it, and whether it was told to stop. */
	setup?: { job: (Pick<NonNullable<Setup["job"]>, "background"> & { stopping?: boolean }) | null } | null;
	/** Whether Windows asks the player about the way into the server, and whether his folder is being taken or let go. */
	client?: { entry: { kind: string }; work?: string | null } | null;
	/** Whether Windows asks about the voice, and whether the step of the administrator works. */
	voice?: { helper: { kind: string } } | null;
	admins?: { work: unknown } | null;
	/** Whether the step of the bots that settle the world works, and whether the server is about to take its order. */
	population?: { work: unknown; state: { kind: string } } | null;
};

/** `visible` - nobody sees the seconds of a hidden window. */
export function pauseAfter(state: Loading | null, visible = true): number {
	if (!state) {
		return POLL_MS;
	}
	const job = state.setup?.job;
	// A press the player waits for: it is over in a few seconds.
	const pressed = Boolean(job?.stopping || state.admins?.work || state.population?.work);
	if ((job && !job.background) || pressed) {
		return visible ? JOB_POLL_MS : LOADING_POLL_MS;
	}
	if (state.sleep && (state.sleep.busy || state.sleep.stage !== "idle")) {
		return SLEEP_POLL_MS;
	}
	const { gameServer, loginServer, chatModel, memoryModel } = state.running;
	const loads = [gameServer, loginServer, chatModel, memoryModel].some(({ activity }) => activity === "starting");
	const { world } = state.verdict;
	const { entry, work } = state.client ?? {};
	const takes = world === "running" && (state.population?.state.kind === "ordered" || state.population?.state.kind === "stopping");
	const asks = entry?.kind === "asking" || entry?.kind === "slow" || Boolean(work) || state.voice?.helper.kind === "asking";
	// The work beside a game is looked at less often than one the player waits for.
	return job || loads || asks || takes || world === "starting" || world === "stopping" || world === "restarting" || world === "databaseBusy" ? LOADING_POLL_MS : POLL_MS;
}

/**
 * Nothing is asked behind the back of the player, except about a world that wakes and about the setup. Otherwise the launcher would
 * miss that it did: the world played and stopped while the window was minimized would look like one that never came up. And the setup
 * takes minutes: its end is there when the player comes back.
 */
export function mayLook(visible: boolean, state: Pick<Loading, "verdict" | "setup"> | null): boolean {
	return visible || state?.verdict.world === "starting" || Boolean(state?.setup?.job);
}

/**
 * The answer of a start is newer than that of any check asked before the start was over: the core does one thing at a time, and
 * such a check may have looked before the start. It would draw the button open again.
 */
export class Answers<T> {
	private starts = 0;

	/** null - the answer is out of date. */
	async ofCheck(ask: () => Promise<T>): Promise<T | null> {
		const before = this.starts;
		const answer = await ask();
		return before === this.starts ? answer : null;
	}

	async ofCommand<A>(run: () => Promise<A>): Promise<A> {
		this.starts++;
		try {
			return await run();
		} finally {
			this.starts++;
		}
	}
}

export class Rechecker {
	private readonly check: Options["check"];
	private readonly wanted: Options["wanted"];
	private readonly pause: () => number;
	private readonly now: () => number;
	private running: "no" | "quiet" | "loud" = "no";
	private startedAt = Number.NEGATIVE_INFINITY;
	private next: { at: number; quiet: boolean } | null = null;
	private timer: ReturnType<typeof setTimeout> | undefined;
	private stopped = false;

	constructor({ check, wanted, pause = () => POLL_MS, now = () => performance.now() }: Options) {
		this.check = check;
		this.wanted = wanted;
		this.pause = pause;
		this.now = now;
	}

	/** The start of the program and the button. During a quiet check a loud one follows it at once. */
	press(): void {
		if (this.running === "no") {
			this.run(false);
		} else if (this.running === "quiet") {
			this.plan(this.now(), false);
		}
	}

	/** The window is in front again: a quiet check, at once or, sooner than the pause allows, when the pause is over. */
	focus(): void {
		this.plan(this.startedAt + FOCUS_PAUSE_MS, true);
	}

	/** The window is seen again after it was not: the quiet checks go on. */
	shown(): void {
		if (this.running === "no") {
			this.plan(this.startedAt + this.pause(), true);
		}
	}

	/** An answer came past the checks, from a start: the next check comes no later than after its pause. */
	answered(): void {
		this.plan(this.now() + this.pause(), true);
	}

	stop(): void {
		this.stopped = true;
		clearTimeout(this.timer);
	}

	private plan(at: number, quiet: boolean): void {
		const next = this.next;
		this.next = next ? { at: Math.min(at, next.at), quiet: quiet && next.quiet } : { at, quiet };
		this.arm();
	}

	private arm(): void {
		clearTimeout(this.timer);
		if (!this.next || this.running !== "no" || this.stopped) {
			return;
		}
		const delay = this.next.at - this.now();
		if (delay > 0) {
			this.timer = setTimeout(() => this.due(), delay);
		} else {
			this.due();
		}
	}

	private due(): void {
		const next = this.next;
		if (next && next.quiet && !this.wanted()) {
			// shown() plans it again.
			this.next = null;
		} else if (next) {
			this.run(next.quiet);
		}
	}

	private run(quiet: boolean): void {
		clearTimeout(this.timer);
		this.next = null;
		this.running = quiet ? "quiet" : "loud";
		this.startedAt = this.now();
		void this.check(quiet).then(() => {
			this.running = "no";
			this.plan(this.now() + this.pause(), true);
		});
	}
}
