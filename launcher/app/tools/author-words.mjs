// The author's Russian words of the page settings.html (src\aibots\web\settings.js) -> src\i18n\author.ru.json: the names and the
// explanations of the keys (LABELS), the groups of the classes (MIX_GROUPS), the periods of the Seven Signs (SIGNS_PERIODS), the
// blocks of the tab "server" with their keys (SERVER_BLOCKS).
// The page is run as Node runs it - its own part for the browser does not start without a document - in a context that has nothing
// but `module`: no files, no network, no process. Run it after a merge of the author's work: npm run author-words.
// tests\authorWords.test.ts fails while the file differs from what this gives.
import { readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import vm from "node:vm";

export const PAGE = new URL("../../../src/aibots/web/settings.js", import.meta.url);
export const WORDS = new URL("../src/i18n/author.ru.json", import.meta.url);

const isText = (value) => typeof value === "string" && value.trim() !== "";

/** The text of author.ru.json; throws when the page has not the words the launcher takes. */
export function authorWords(source) {
	const context = vm.createContext({ module: { exports: {} } });
	vm.runInContext(source.replaceAll("\r\n", "\n"), context, { filename: "settings.js", timeout: 5000 });
	// Through JSON: nothing of the other context but the data.
	const { LABELS, MIX_GROUPS, SIGNS_PERIODS, SERVER_BLOCKS } = JSON.parse(JSON.stringify(context.module.exports));
	const labels = Object.entries(LABELS ?? {});
	const groups = Object.entries(MIX_GROUPS ?? {});
	if (labels.length === 0 || !labels.every(([, words]) => isText(words.title) && isText(words.hint))) {
		throw new Error("settings.js: LABELS is not { key: { title, hint } }");
	}
	if (groups.length === 0 || !groups.every(([, words]) => Array.isArray(words) && words.length === 2 && words.every(isText))) {
		throw new Error("settings.js: MIX_GROUPS is not { group: [word, professions] }");
	}
	if (!Array.isArray(SIGNS_PERIODS) || SIGNS_PERIODS.length !== 4 || !SIGNS_PERIODS.every(isText)) {
		throw new Error("settings.js: SIGNS_PERIODS is not four lines");
	}
	const blocks = Array.isArray(SERVER_BLOCKS) ? SERVER_BLOCKS : [];
	if (blocks.length === 0 || !blocks.every((block) => isText(block?.title) && Array.isArray(block.keys) && block.keys.length > 0 && block.keys.every(isText))) {
		throw new Error("settings.js: SERVER_BLOCKS is not [{ title, keys }]");
	}
	return `${JSON.stringify({ LABELS, MIX_GROUPS, SIGNS_PERIODS, SERVER_BLOCKS }, null, "\t")}\n`;
}

// The letter of the drive may come in either case.
if (process.argv[1]?.toLowerCase() === fileURLToPath(import.meta.url).toLowerCase()) {
	writeFileSync(WORDS, authorWords(readFileSync(PAGE, "utf8")));
	console.log(`written: ${fileURLToPath(WORDS)}`);
}
