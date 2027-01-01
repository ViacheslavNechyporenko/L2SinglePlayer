import type { windowsRu } from "./windowsRu";

// The same in English: the compiler asks for every key of the Russian ones.
export const windowsEn: Record<keyof typeof windowsRu, string> = {
	"app.minimizeToClock": "Minimize to the clock",

	"windows.title": "Windows",
	"windows.toClock": "Minimize to the clock",
	"windows.toClock.on": "The Minimize button hides the launcher in an icon by the clock. A click on the icon brings the window back.",
	"windows.toClock.off": "The Minimize button leaves the launcher on the taskbar, as any other program.",
	"windows.servers": "Show the windows of the servers and of the language models",
	"windows.servers.on": "The windows of the servers and of the language models open together with the world.",
	"windows.servers.off": "The world starts without black windows, and the windows of the servers are hidden in the icon of the launcher by the clock.",
	"windows.servers.when": "The windows of the servers change at once, the black ones from the next start of the world. While the world is running, the window of a server can be opened from the menu of the icon by the clock.",
	"windows.servers.models": "If the language models are still working when the world is asleep, the line “Stop the language models” in the menu of the icon by the clock or the same button on “Home” stops them.",

	"tray.open": "Open the launcher",
	"tray.gameWindow": "Window of the game server",
	"tray.loginWindow": "Window of the login server",
	"tray.stopModels": "Stop the language models",
	"tray.close": "Close the launcher",
	"tray.hint": "L2 Single Player is minimized to the clock. Its icon is by the clock; if you do not see it, press the arrow “^”. A click on the icon brings the window back.",

	"tray.state.noRoot": "Game folder not found",
	"tray.state.databaseLost": "The world runs without its database: progress is not saved",
	"tray.state.running": "The world is running",
	"tray.state.loginStopped": "The login server is not running",
	"tray.state.starting": "The world is waking",
	"tray.state.stopping": "The world is falling asleep",
	"tray.state.restarting": "The world is restarting",
	"tray.state.occupied": "The port of the server is taken by another program",
	"tray.state.unknown": "The state of the world is unknown",
	"tray.state.gameStopped": "The game server is not running",
	"tray.state.installing": "Installing",
	"tray.state.repairing": "Repairing",
	"tray.state.halfWorld": "The repair of the world is not finished",
	"tray.state.updating": "An update or a setup step is working",
	"tray.state.databaseBusy": "The database is busy",
	"tray.state.blocked": "Not fully installed",
	"tray.state.noStartFile": "Start files are missing",
	"tray.state.databaseOccupied": "The port of the database is taken by another program",
	"tray.state.databaseStopped": "The database is not running",
	"tray.state.databaseUnknown": "The state of the database is unknown",
	"tray.state.asleep": "The world is asleep",

	"home.trouble.database": "The world did not wake: its database did not start. The reason is in the log setup\\logs\\32_local_db_run.log.",
	"home.trouble.file": "The world did not wake: Windows did not start the file {file}. Check that it is in its place and wake the world again.",
	"home.trouble.unnamed": "The world did not wake: Windows did not start one of the files of the world. Wake the world again.",
};
