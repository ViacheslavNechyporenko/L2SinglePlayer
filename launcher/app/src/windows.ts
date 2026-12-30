// The windows of the launcher and of the world: whether the launcher goes to an icon by the clock, whether the servers and the language
// models show their windows, and the words of that icon - the core knows no language.
// No DOM and no React here: tests\windows.test.ts runs it.
import type { Translate, WordArgs, WordKey } from "./i18n";
import type { Order, ProjectState, World } from "./project";

// ---------------------------------------------------------------------------------------------------------------- the settings

const TO_CLOCK_KEY = "l2sp.minimizeToClock";
const OFF = "off";
const SERVER_WINDOWS_KEY = "l2sp.serverWindows";
const ON = "on";
const HINTED_KEY = "l2sp.clockHint";
const GIVEN = "given";

/** "Minimize" hides the launcher in its icon by the clock: on until it is switched off. */
export function minimizesToClock(): boolean {
	return localStorage.getItem(TO_CLOCK_KEY) !== OFF;
}

export function saveMinimizesToClock(toClock: boolean): void {
	if (toClock) {
		localStorage.removeItem(TO_CLOCK_KEY);
	} else {
		localStorage.setItem(TO_CLOCK_KEY, OFF);
	}
}

/** The servers and the language models show their windows: off until it is switched on. */
export function showsServerWindows(): boolean {
	return localStorage.getItem(SERVER_WINDOWS_KEY) === ON;
}

export function saveShowsServerWindows(shows: boolean): void {
	if (shows) {
		localStorage.setItem(SERVER_WINDOWS_KEY, ON);
	} else {
		localStorage.removeItem(SERVER_WINDOWS_KEY);
	}
}

// ------------------------------------------------------------------------------------------------------------------- the start

/** The only maker of this order: its fields are the arguments of "wake_world". */
export function wakeOrder(anyway: boolean, showWindows: boolean): Extract<Order, { kind: "wake" }> {
	return { kind: "wake", anyway, showWindows };
}

export interface TroubleLine {
	word: WordKey;
	args?: WordArgs;
}

/** What exactly did not start; null - nothing is known. */
export function troubleLine(trouble: ProjectState["startTrouble"]): TroubleLine | null {
	if (!trouble) {
		return null;
	}
	if (trouble.kind === "database") {
		return { word: "home.trouble.database" };
	}
	return trouble.file === null ? { word: "home.trouble.unnamed" } : { word: "home.trouble.file", args: { file: trouble.file } };
}

/** The one line about a start that failed. A known reason takes the place of the common words: they send the player to the log of a game
 * server that was not even started. null - nothing failed. */
export function wakeFailure(startTrouble: ProjectState["startTrouble"], wakeFailed: boolean): TroubleLine | null {
	return troubleLine(startTrouble) ?? (wakeFailed ? { word: "home.wakeFailed" } : null);
}

// -------------------------------------------------------------------------------------------------------- the icon by the clock

/** The words of the icon and of its menu, as the command "set_tray" takes them. */
export interface TrayWords {
	open: string;
	play: string;
	gameWindow: string;
	loginWindow: string;
	stopModels: string;
	close: string;
	tooltip: string;
	/** For a state that is not in `states`. */
	unknownState: string;
	/** By verdict.world, one short line each. */
	states: Record<string, string>;
}

/** Every state has its line: one without it is an error of tsc. */
const STATES: Record<World, WordKey> = {
	noRoot: "tray.state.noRoot",
	databaseLost: "tray.state.databaseLost",
	running: "tray.state.running",
	loginStopped: "tray.state.loginStopped",
	starting: "tray.state.starting",
	stopping: "tray.state.stopping",
	restarting: "tray.state.restarting",
	occupied: "tray.state.occupied",
	unknown: "tray.state.unknown",
	gameStopped: "tray.state.gameStopped",
	installing: "tray.state.installing",
	repairing: "tray.state.repairing",
	halfWorld: "tray.state.halfWorld",
	updating: "tray.state.updating",
	databaseBusy: "tray.state.databaseBusy",
	blocked: "tray.state.blocked",
	noStartFile: "tray.state.noStartFile",
	databaseOccupied: "tray.state.databaseOccupied",
	databaseStopped: "tray.state.databaseStopped",
	databaseUnknown: "tray.state.databaseUnknown",
	playable: "tray.state.asleep",
	ready: "tray.state.asleep",
};

export function trayWords(t: Translate): TrayWords {
	return {
		open: t("tray.open"),
		play: t("home.play"),
		gameWindow: t("tray.gameWindow"),
		loginWindow: t("tray.loginWindow"),
		stopModels: t("tray.stopModels"),
		close: t("tray.close"),
		tooltip: t("app.name"),
		unknownState: t("tray.state.unknown"),
		states: Object.fromEntries(Object.entries(STATES).map(([world, word]) => [world, t(word)])),
	};
}

/** Said once: where the window has gone. */
export interface TrayHint {
	title: string;
	text: string;
}

export function trayHint(t: Translate): TrayHint {
	return { title: t("app.name"), text: t("tray.hint") };
}

/**
 * The hint goes along until the window has hidden with it once. `hide` answers whether the window is in the icon: false - there is no
 * icon, the core has minimized the window as usual, and the player has seen no hint.
 */
export async function hideToClock(hint: TrayHint, hide: (hint: TrayHint | null) => Promise<boolean>): Promise<void> {
	const given = localStorage.getItem(HINTED_KEY) === null ? hint : null;
	const hidden = await hide(given);
	if (hidden && given) {
		localStorage.setItem(HINTED_KEY, GIVEN);
	}
}
