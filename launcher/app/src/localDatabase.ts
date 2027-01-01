// The database of the game folder itself in words: how it is and when the page offers to stop it. What is true is decided by the
// core (src-tauri\src\local_db.rs). No DOM and no React here: tests\localDatabase.test.ts runs it.
import type { Activity, Busy, LocalDatabase, ProjectState, StepFailure } from "./project";

type Seen<Names extends keyof ProjectState["running"]> = { running: Pick<ProjectState["running"], Names> };

/** "Asleep" is the usual state of a folder whose world sleeps: the database starts with it. One that is not ready will not. */
export function databaseWord({
	running: { database },
	verdict,
}: Seen<"database"> & { verdict: Pick<ProjectState["verdict"], "world"> }): "database.asleep" | `activity.${Activity}` {
	const asleep = database.activity === "stopped" && database.local?.ready && verdict.world !== "databaseLost";
	return asleep ? "database.asleep" : `activity.${database.activity}`;
}

/** What is left of a failed stop after a fresh answer of the core; null - forgotten for good. */
export function failureAfter(
	last: StepFailure | null,
	state: Seen<"database" | "gameServer" | "loginServer"> | null,
): StepFailure | null {
	if (!last || !state) {
		return last;
	}
	const { database, gameServer, loginServer } = state.running;
	const down = database.activity === "stopped" || database.activity === "occupied";
	const worldSleeps = gameServer.activity === "stopped" && loginServer.activity === "stopped";
	// "closed" - the world or a step of the setup was first, and the fresh state says so itself.
	return !down && worldSleeps && last.kind !== "closed" ? last : null;
}

export interface Stop {
	/** The database stayed at work without the world. */
	stuck: boolean;
	/** The button is there: it can be pressed, or it is pressed and works. */
	button: "open" | "closed" | "stopping" | null;
	/** Why it still works; null - nothing to say. */
	failure: "database.timedOut" | "memory.notStarted" | "database.failed" | null;
}

/** null - nothing to offer. `failed` - how the last stop ended, see failureAfter. */
export function stopOf(local: LocalDatabase | null, busy: Busy | null, failed: StepFailure["kind"] | null): Stop | null {
	const stopping = busy === "stopDatabase";
	if (!local || (!stopping && !local.stuck && !failed)) {
		return null;
	}
	const word = failed === "timedOut" ? "database.timedOut" : failed === "notStarted" ? "memory.notStarted" : "database.failed";
	return {
		stuck: local.stuck || stopping,
		button: stopping ? "stopping" : !local.stuck ? null : busy === null ? "open" : "closed",
		failure: failed && !stopping ? word : null,
	};
}
