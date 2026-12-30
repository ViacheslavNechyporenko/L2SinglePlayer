// The numbers of the project (the file VERSION): yyyy.MM.dd, and yyyy.MM.dd.2 and on for the next ones of the same day. The rules are of
// setup\00_version.ps1, and of src-tauri\src\project_version.rs, which brings the numbers of the channels.

const NUMBER = /^(\d{4})\.(\d{2})\.(\d{2})(?:\.([1-9]\d{0,2}))?$/;

function partsOf(version: string): number[] | null {
	const [year, month, day, merge] = (NUMBER.exec(version)?.slice(1) ?? []).map((part) => Number(part ?? 1));
	if (!year || !month || !day || !merge) {
		return null;
	}
	const date = new Date(0);
	date.setUTCFullYear(year, month - 1, day);
	return date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? [year, month, day, merge] : null;
}

export function isProjectVersion(value: unknown): value is string {
	return typeof value === "string" && partsOf(value) !== null;
}

/** Below zero - `a` goes before `b`; null - one of them is no number. */
export function compareProjects(a: string, b: string): number | null {
	return compareParts(partsOf(a), partsOf(b));
}

/** Part by part, from the first one. */
export function compareParts(first: number[] | null, second: number[] | null): number | null {
	if (!first || !second) {
		return null;
	}
	const at = first.findIndex((part, index) => part !== second[index]);
	return at < 0 ? 0 : first[at]! < second[at]! ? -1 : 1;
}
