import type { launcherRu } from "./launcherRu";

// A new version of the launcher itself (src\launcherRelease.ts), in English.
export const launcherEn: Record<keyof typeof launcherRu, string> = {
	"updates.project": "Project {version}",
	"updates.launcher": "Launcher {version}",
	"updates.notAsked": "The launcher does not check this folder by itself: the page Setup says how to update it.",

	"launcher.news.unknown": "Not checked yet whether there is a new one.",
	"launcher.news.latest": "This is the latest version.",
	"launcher.news.newer": "Launcher {version} is out.",
	"launcher.news.newerTrial": "Launcher {version} is out, a pre-release.",
	"launcher.checkFailed.noCurl": "There is nothing to check with: this Windows has no curl.exe. Update Windows.",
	"launcher.checkFailed.noAnswer": "GitHub did not answer. Check the internet and try again.",
	"launcher.checkFailed.refused": "GitHub did not say whether there is a new launcher. Try later.",
	"launcher.checkFailed.error": "The check did not work.",

	"launcher.new.title": "Launcher {version} is out",
	"launcher.new.own": "You have {version}.",
	"launcher.new.trial": "It is a pre-release: it may have mistakes. You have {version}.",
	"launcher.new.download": "Open the page and download the file L2SinglePlayer-setup.exe from it.",
	"launcher.new.install": "Put the world to sleep, close the launcher, start this file and keep the same folder. The world, the database and the client stay.",
	"launcher.new.skip": "Skip this version",
	"launcher.new.later": "Later",
	"launcher.old.title": "A new launcher is needed",
	"launcher.old.about": "You have launcher {version}, and the project needs a newer one.",
	"launcher.old.none": "There is no newer launcher on GitHub yet. Try later.",
	"launcher.open": "Open the page",
	"launcher.openFailed": "The page did not open. Try again.",
};
