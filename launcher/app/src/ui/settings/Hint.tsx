// The "?" beside the name of a setting: its explanation in a popover.
import { useId, type ReactNode, type ToggleEvent } from "react";
import { useWords } from "../../i18n";

/** The popover lies in the top layer: it is put under its button when it opens, and stays inside the window. */
function place(event: ToggleEvent<HTMLDivElement>, button: HTMLElement | null) {
	if (event.newState !== "open" || !button) {
		return;
	}
	const popover = event.currentTarget;
	const near = button.getBoundingClientRect();
	const width = Math.min(420, window.innerWidth - 16);
	popover.style.width = `${width}px`;
	popover.style.left = `${Math.max(8, Math.min(near.left, window.innerWidth - width - 8))}px`;
	const below = near.bottom + 6;
	popover.style.top = `${below}px`;
	popover.style.bottom = "auto";
	requestAnimationFrame(() => {
		const height = popover.getBoundingClientRect().height;
		if (below + height > window.innerHeight - 8) {
			popover.style.top = `${Math.max(8, near.top - height - 6)}px`;
		}
	});
}

export function Hint({ name, children }: { name: string; children: ReactNode }) {
	const { t } = useWords();
	const id = useId();
	return (
		<>
			<button type="button" id={`${id}-button`} className="setting-help" popoverTarget={`${id}-hint`} aria-label={t("author.help", { name })}>
				?
			</button>
			<div id={`${id}-hint`} popover="auto" className="setting-hint" onBeforeToggle={(event) => place(event, document.getElementById(`${id}-button`))}>
				{children}
			</div>
		</>
	);
}

/** The name with its "?", which goes to a new line only with the last word of the name. */
export function Title({ title, children }: { title: string; children: ReactNode }) {
	const last = title.lastIndexOf(" ") + 1;
	return (
		<div className="setting-title">
			{title.slice(0, last)}
			<span className={title.length - last < 24 ? "setting-last" : undefined}>
				{title.slice(last)} <Hint name={title}>{children}</Hint>
			</span>
		</div>
	);
}
