// The works that do not touch the server: the bot AI model (step 08), the game itself (step 37) and the voice of the companions (step 25).
// The world lives on beside them, and none waits for the good end of another. What is true is decided by the core
// (src-tauri\src\setup_phases.rs is_aside). No DOM and no React here: tests\client.test.ts runs it.
import type { Job, JobEnd, Setup, StageId, World } from "./project";

export type Aside = "llm" | "client" | "voice";
/** In the order of the work. */
export const ASIDES: readonly Aside[] = ["llm", "client", "voice"];

const AWAKE: readonly World[] = ["running", "loginStopped", "databaseLost", "starting", "restarting", "occupied", "unknown"];

/** The world is awake, or may be: a model that comes now waits for its next start. Asleep it only has to be woken. */
export function maybeAwake({ world }: { world: World }): boolean {
	return AWAKE.includes(world);
}

/** Which of them. */
export type Which = Record<Aside, boolean>;

export function which(is: (one: Aside) => boolean): Which {
	return { llm: is("llm"), client: is("client"), voice: is("voice") };
}

/** Those of them, in the order of the work. */
export function named(some: Which): Aside[] {
	return ASIDES.filter((one) => some[one]);
}

export function isAside(stage: StageId): stage is Aside {
	return (ASIDES as readonly StageId[]).includes(stage);
}

/** The work has not come to the end of this stage yet. */
export function comes(job: Pick<Job, "stages"> | null | undefined, stage: Aside): boolean {
	return job?.stages.some(({ id, state }) => id === stage && (state === "waiting" || state === "running")) ?? false;
}

/** What comes beside the world now, and how much of it is here; null - nothing does. */
export function asideNow(setup: Pick<Setup, "job"> | null | undefined): { stage: Aside; percent: number } | null {
	const job = setup?.job;
	if (!job?.background || job.asidePercent === null) {
		return null;
	}
	const ids = job.stages.map(({ id }) => id).filter(isAside);
	// Between two stages none of them runs: the next one is named, and after the last one that one.
	const stage = job.stages.find(({ id, state }) => isAside(id) && state === "running")?.id ?? ids.find((id) => comes(job, id)) ?? ids.at(-1);
	return stage && isAside(stage) ? { stage, percent: job.asidePercent } : null;
}

/** The step works past the launcher: the wizard does it, or a launcher that left no word of it. One left by this launcher is its own again. */
export function elsewhere(setup: Pick<Setup, "closed"> | null | undefined): Aside | null {
	return ASIDES.find((one) => setup?.closed === `${one}Elsewhere`) ?? null;
}

type Ended = Pick<JobEnd, "kind" | "result" | "stages">;

/** The stage this work has come to, when it did not come to its good end. */
function brokeAt({ result }: Pick<JobEnd, "result">): StageId | null {
	return result.kind === "failed" || result.kind === "broken" || result.kind === "stopped" ? result.stage : null;
}

/** Which of them this work was to bring and has not brought. */
export function notCome({ result, stages }: Ended): Which {
	const at = brokeAt({ result });
	return which((one) => one === at || stages.some(({ id, state }) => id === one && state !== "done" && state !== "skipped"));
}

/** How the last try to bring this one ended; null - well, or it was not tried. */
export function leftAt({ result, also }: Pick<JobEnd, "result" | "also">, one: Aside): "failed" | "broken" | "stopped" | null {
	const at = result.kind === "failed" || result.kind === "broken" || result.kind === "stopped" ? result : null;
	return at?.stage === one ? at.kind : also.some(({ stage }) => stage === one) ? "failed" : null;
}

/** The same, but for what has come since: only these can be asked for once more. */
export function asideLeft(last: Ended, setup: Pick<Setup, "install"> | null): Which {
	const lacks = notCome(last);
	return which((one) => lacks[one] && setup?.install[one] != null);
}

/** Whatever the server needed is done, only something of these did not come: a step failed, it broke off, or the player has stopped it. */
export function endedAside(last: Ended, setup: Pick<Setup, "install"> | null): "failed" | "broken" | "stopped" | null {
	const { result, kind } = last;
	if (result.kind === "stopped") {
		return "stopped";
	}
	if (result.kind !== "failed" && result.kind !== "broken") {
		return null;
	}
	if (isAside(result.stage)) {
		return result.kind;
	}
	// The server came to its end by somebody else after the launcher was closed.
	const left = named(asideLeft(last, setup)).length > 0;
	return result.kind === "broken" && kind === "install" && setup?.install.stages.length === 0 && left ? "broken" : null;
}
