// The way of a folder to another channel: what the player sees before he goes. The core looks at all of it anew before it touches anything
// (src-tauri\src\setup_job.rs), so this only explains.
import type { Busy, Setup, UpdateAnswer } from "./project";
import { compareProjects } from "./projectVersion";
import { updateClosed, updatedBy, ZIP_CHANNELS, type Channel } from "./setup";

export interface Turn {
	channel: Channel;
	/** What is given out there now; of the channel of the folder - what is in the folder. */
	version: string | null;
	/** older - it would take the folder back; unknown - one of the numbers is not known. */
	state: "now" | "open" | "older" | "unknown";
}

/** `own` - the number of this folder. */
export function turnsOf(branch: string, own: string | null, versions: UpdateAnswer["versions"]): Turn[] {
	return ZIP_CHANNELS.map((channel): Turn => {
		if (channel === branch) {
			return { channel, version: own, state: "now" };
		}
		const version = versions?.[channel] ?? null;
		const order = version && own ? compareProjects(version, own) : null;
		return { channel, version, state: order === null ? "unknown" : order < 0 ? "older" : "open" };
	});
}

/** Where "Go" leads: what the player has picked, or the only way there is. */
export function wayOf(turns: Turn[], picked: Channel | null): Turn | null {
	const open = turns.filter(({ state }) => state === "open");
	return open.find(({ channel }) => channel === picked) ?? (open.length === 1 ? open[0]! : null);
}

/** A folder from an archive has its channels in the card itself; one whose update broke off has to end that first. */
export function offersSwitch({ folder, unfinished }: Pick<Setup, "folder" | "unfinished">): boolean {
	return updatedBy(folder) === "channel" && !unfinished;
}

export function maySwitch(setup: Setup, busy: Busy | null): boolean {
	return setup.job === null && busy === null && updateClosed(setup) === null;
}

/** The switch that was begun and has not come to its end: what "Repeat" is about. `to` - where the player wanted to. */
export function switchLeft(folder: Setup["folder"] | null, to: Channel | null): Channel | null {
	return folder?.kind === "git" && updatedBy(folder) === "channel" && folder.branch !== to ? to : null;
}
