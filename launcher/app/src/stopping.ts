// Stopping a download beside the world: when it is offered, and how long the word that it did not stop is said. Whether it may be stopped is
// decided by the core (Job.canStop). No DOM and no React here: tests\stopping.test.ts runs it.
import type { Busy, Check, Job, SetupFailure, StepFailure } from "./project";

export interface Stop {
	/** open - it can be pressed; stopping - it was; closed - another press is on its way; locked - this minute it cannot be broken off
	 * without harm. */
	state: "open" | "stopping" | "closed" | "locked";
}

/** null - nothing comes beside the world: a work on the server is not stopped. */
export function stopOf(job: Pick<Job, "background" | "canStop" | "stopping"> | null | undefined, busy: Busy | null): Stop | null {
	if (!job?.background) {
		return null;
	}
	if (job.stopping || busy === "stopLoading") {
		return { state: "stopping" };
	}
	return { state: job.canStop ? (busy === null ? "open" : "closed") : "locked" };
}

/** Why the download goes on after "Stop": the press was not taken, or its programs have not ended. null - nothing of the kind, or it is being
 * stopped once more. */
export function stopFailure({ refused, setupFailure, job }: { refused: Check["refused"]; setupFailure: SetupFailure | null; job: Pick<Job, "stopping" | "stopFailed"> | null | undefined }): { details: string | null } | null {
	if (job?.stopping) {
		return null;
	}
	const failure: StepFailure | null = setupFailure?.of === "stopLoading" ? setupFailure : (job?.stopFailed ?? null);
	return refused?.order.kind === "stopLoading" ? { details: refused.details } : failure && { details: failure.details };
}

/** The last press of the setup came to nothing, and this is still of use: a work that goes on takes away the word that it was not begun, and
 * the end of the download the word that it did not stop. */
export function keepsFailure(failure: SetupFailure, job: Job | null): boolean {
	return failure.of === "stopLoading" ? job !== null : job === null;
}
