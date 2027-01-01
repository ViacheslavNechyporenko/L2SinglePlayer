// The language models that stayed at work while the world sleeps: the line and the button of the Home page. Whether they may be stopped is
// decided by the core (ProjectState.modelsLeft). No DOM and no React here: tests\models.test.ts runs it.
import type { WordArgs, WordKey } from "./i18n";
import type { Busy, ProjectState } from "./project";

export interface ModelsStop {
	word: Extract<WordKey, `home.models${string}`>;
	args?: WordArgs;
	tone: "quiet" | "attention";
	/** closed - another press is on its way; stopping - this one is. */
	button: "open" | "closed" | "stopping";
}

/** null - nothing to offer. */
export function modelsStop(left: ProjectState["modelsLeft"], busy: Busy | null): ModelsStop | null {
	if (busy === "stopModels") {
		// A quiet check in between may find them gone already: the button does not go away before the answer.
		return { word: "home.modelsStop", tone: "quiet", button: "stopping" };
	}
	if (!left) {
		return null;
	}
	const { list, failed } = left;
	return { word: failed ? "home.modelsStuck" : "home.modelsLeft", args: { list }, tone: failed ? "attention" : "quiet", button: busy === null ? "open" : "closed" };
}
