import type { aboutRu } from "./aboutRu";

// The pages "About" (src\ui\About.tsx) and "Support the project" (src\ui\Support.tsx), in English.
export const aboutEn: Record<keyof typeof aboutRu, string> = {
	"nav.about": "About",

	"about.subtitle": "Who makes it and where to find help",
	"about.what": "Lineage 2 Interlude for one player. Bots live in its world: they level up, trade, join clans and talk to you. Everything runs on your computer.",
	"about.versions": "Launcher {launcher}, project {project}",
	"about.launcherOnly": "Launcher {launcher}",
	"about.link.project": "Page on GitHub",
	"about.link.guide": "Guide (in Russian)",
	"about.link.telegram": "Help in Telegram",
	"about.openFailed": "The browser did not open. The address of the page: {address}",

	"about.people": "Developers",

	"nav.support": "Support us",
	"support.subtitle": "Only if you wish: everything works without paying",
	"support.thanks": "Thank you for playing",
	"support.about": "The project is free and has nothing paid inside. If you like it, you can support the developers with any sum.",
	"support.open": "Open the page",
	"support.copy": "Copy",
	"support.copied": "Copied",
	"support.copyFailed": "It was not copied. Select the number with the mouse and press Ctrl+C.",

	"about.thanks": "What it is built on",
	"about.thanks.mobius": "The game server is L2J Mobius, licence GPLv3. The module of the bots is distributed on the same terms.",
	"about.thanks.models": "The bot AI is Qwen3, licence Apache 2.0. llama.cpp runs it.",
	"about.thanks.game": "Lineage 2 is a trademark of NCSOFT. The project has nothing to do with this company.",
};
