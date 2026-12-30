// The buttons of the pages "About" and "Support the project" that open a page of the web by its id (about.json).
import { useCallback, useRef, useState } from "react";
import { addressOf } from "../about";
import { useWords } from "../i18n";
import type { Core } from "../project";

export interface Links {
	open: (id: string) => void;
	/** The one that did not open. */
	failed: string | null;
}

export function useLinks(openLink: Core["openLink"]): Links {
	const [failed, setFailed] = useState<string | null>(null);
	/** Two quick clicks would open two windows of the browser. */
	const pressed = useRef(false);
	const open = useCallback(
		async (id: string) => {
			if (pressed.current) {
				return;
			}
			pressed.current = true;
			setFailed(null);
			try {
				await openLink(id);
			} catch {
				setFailed(id);
			}
			pressed.current = false;
		},
		[openLink],
	);
	return { open: (id) => void open(id), failed };
}

/** The address itself: the player can type it. */
export function LinkFailure({ failed }: { failed: string | null }) {
	const { t } = useWords();
	return (
		failed !== null && (
			<p className="tone-attention address" role="alert">
				{t("about.openFailed", { address: addressOf(failed) })}
			</p>
		)
	);
}
