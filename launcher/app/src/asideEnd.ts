// How a work ended that was to bring the bot AI model, the game or the voice, in words: what has come, what has not, what to do. The server
// has its own words (setup.ts). No DOM and no React here: tests\client.test.ts and tests\stopping.test.ts run it.
import { asideLeft, ASIDES, named, notCome, type Aside, type Which } from "./aside";
import { reasonWord } from "./client";
import type { WordKey } from "./i18n";
import { meanwhile } from "./llm";
import { notPlaced } from "./population";
import type { JobEnd, StageId, StepFailure } from "./project";
import type { End, Seen } from "./setup";
import type { Line } from "./sleep";
import { voiceReason } from "./voice";

/** Words by which of them it is about: each has its own, and so have the model with the game; any other company has one for all. */
export function byWhich<T>(some: Which, words: Record<Aside | "both" | "more", T>): T {
	const names = named(some);
	if (names.length > 1) {
		return some.voice ? words.more : words.both;
	}
	return words[names[0] ?? "llm"];
}

/** Why a step of theirs did not go well, but for the words of the step itself. */
function whyAside(stage: StageId, { kind, details }: StepFailure): Line[] {
	if (kind === "failed") {
		const reason = stage === "client" ? reasonWord(details, stage) : stage === "voice" ? voiceReason(details) : null;
		return reason ? [{ word: reason, tone: "attention" }] : [];
	}
	return kind === "noStep" ? [] : [{ word: `setup.failed.${kind}`, tone: "attention" }];
}

const CAME = { llm: "setup.failed.llmCame", client: "setup.failed.clientCame", voice: "setup.failed.voiceCame" } as const satisfies Record<Aside, WordKey>;

const TITLES = {
	failed: { llm: "setup.unfinished.llm", client: "setup.unfinished.client", voice: "setup.unfinished.voice", both: "setup.unfinished.both", more: "setup.unfinished.more" },
	broken: { llm: "setup.interrupted.llm", client: "setup.interrupted.client", voice: "setup.interrupted.voice", both: "setup.interrupted.both", more: "setup.interrupted.more" },
} as const;

/** Something of the three did not come. Of the server something is said only when this work has made it, and as it is now. `retry` - the
 * same can be asked for once more; `game` - what the game itself lacks. */
export function asideEnd(last: JobEnd, state: Seen, retry: boolean, game: Line[]): End {
	const { result, also, stages } = last;
	const failure = result.kind === "failed" ? result.failure : null;
	const stopped = result.kind === "stopped";
	const stage = "stage" in result ? result.stage : "llm";
	const lacks = notCome(last);
	const server = last.kind === "install" && state.verdict.ready;
	const lines: Line[] = [];
	if (stopped) {
		lines.push({ word: retry ? "setup.stopped.kept" : "setup.stopped.over", tone: "ok" });
	}
	if (server) {
		const can = meanwhile(state);
		lines.push({ word: "setup.failed.llmServer", tone: "ok" }, ...(can ? [{ word: can, tone: "ok" } as const] : []));
	}
	// What this work has brought all the same.
	const came = ASIDES.filter((one) => !lacks[one] && stages.some(({ id, state: at }) => id === one && at === "done"));
	lines.push(...came.map((one): Line => ({ word: CAME[one], tone: "ok" })));
	if (failure) {
		lines.push(...whyAside(stage, failure));
	} else if (!stopped) {
		lines.push({ word: "setup.interrupted.goesOn", tone: "attention" });
	}
	if (lacks.llm) {
		lines.push({ word: state.llm?.installed ? "setup.failed.llmHere" : "setup.failed.llmWithout", tone: "quiet" });
	}
	if (lacks.client && !state.verdict.clientReady) {
		lines.push({ word: "setup.failed.clientWithout", tone: "quiet" });
	}
	if (lacks.voice) {
		lines.push({ word: "setup.failed.voiceWithout", tone: "quiet" });
	}
	if (retry && !stopped) {
		const again = failure
			? byWhich(asideLeft(last, state.setup), { llm: "setup.failed.llmGoesOn", client: "setup.failed.clientGoesOn", voice: "setup.failed.voiceGoesOn", both: "setup.failed.bothGoesOn", more: "setup.failed.moreGoesOn" } as const)
			: "setup.interrupted.llmGoesOn";
		lines.push({ word: again, tone: "quiet" });
	}
	if (server && !lacks.client) {
		lines.push(...game);
	}
	return {
		title: stopped ? "setup.stopped.title" : byWhich(lacks, TITLES[failure ? "failed" : "broken"]),
		tone: stopped ? "quiet" : "attention",
		lines,
		stage: stopped ? null : stage,
		details: failure && failure.details,
		retry,
		also: also.map((one) => (one.stage === "population" ? notPlaced(one) : { stage: one.stage, lines: [{ word: "setup.failed.stage", tone: "attention" }, ...whyAside(one.stage, one.failure)], details: one.failure.details })),
	};
}
