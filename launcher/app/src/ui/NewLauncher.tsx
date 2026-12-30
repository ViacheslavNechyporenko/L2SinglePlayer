// A new version of the launcher itself: the hook that asks GitHub for it and the window about it. Its line in the settings is in
// SetupUpdate.tsx. The rules - src\launcherRelease.ts.
import { useCallback, useEffect, useRef, useState } from "react";
import { useWords } from "../i18n";
import {
	atStart,
	lastTriedRelease,
	launcherNews,
	offerOf,
	releaseToStore,
	saveRelease,
	saveTriedRelease,
	skippedVersion,
	skipVersion,
	storedRelease,
	type LauncherNews,
	type NewLauncher,
	type StoredRelease,
} from "../launcherRelease";
import type { Core, LauncherAnswer, ProjectState } from "../project";
import { Question } from "./Question";

export interface LauncherUpdates {
	checking: boolean;
	news: LauncherNews;
	/** The last check said nothing; what was known before it stays. */
	failure: { kind: Exclude<LauncherAnswer["kind"], "answered"> | "error"; details: string | null } | null;
	check: () => void;
	/** What the window is about; null - no window. */
	offer: NewLauncher | null;
	/** Until the next start of the launcher. */
	later: () => void;
	skip: (version: string) => void;
	/** The page of the version in the browser; false - it did not open. */
	open: (version: string) => Promise<boolean>;
	openFailed: boolean;
}

/** `enabled` - "Check at the start" of the settings. The folder only says of which versions to tell: there may be none at all. */
export function useLauncherUpdates({ checkLauncher, openLauncherPage }: Core, data: ProjectState | null, enabled: boolean): LauncherUpdates {
	const [stored, setStored] = useState(storedRelease);
	const [checking, setChecking] = useState(false);
	const [failure, setFailure] = useState<LauncherUpdates["failure"]>(null);
	const [openFailed, setOpenFailed] = useState(false);
	const [offers, setOffers] = useState(false);
	/** Two quick clicks come before the page is drawn again. */
	const pressed = useRef(false);
	/** Once, by the first answer of the core: a check by the button opens no window. */
	const looked = useRef(false);

	const check = useCallback(async (): Promise<StoredRelease | null> => {
		if (pressed.current) {
			return null;
		}
		pressed.current = true;
		setChecking(true);
		setFailure(null);
		let next: StoredRelease | null = null;
		try {
			const answer = await checkLauncher();
			const now = Date.now();
			saveTriedRelease(now);
			next = releaseToStore(answer, now);
			if (next) {
				saveRelease(next);
				setStored(next);
			} else {
				const { kind, details } = answer;
				setFailure({ kind: kind === "answered" ? "error" : kind, details });
			}
		} catch (error) {
			setFailure({ kind: "error", details: String(error) });
		}
		setChecking(false);
		pressed.current = false;
		return next;
	}, [checkLauncher]);

	useEffect(() => {
		if (data === null || looked.current) {
			return;
		}
		looked.current = true;
		const tell = (known: StoredRelease | null) => setOffers(offerOf(launcherNews(data.setup?.folder ?? null, data.version, known), skippedVersion()) !== null);
		switch (atStart(enabled, lastTriedRelease(), Date.now())) {
			case "ask":
				void check().then(tell);
				break;
			case "kept":
				tell(stored);
		}
	}, [data, enabled, stored, check]);

	const open = useCallback(
		async (version: string) => {
			setOpenFailed(false);
			try {
				await openLauncherPage(version);
				return true;
			} catch {
				setOpenFailed(true);
				return false;
			}
		},
		[openLauncherPage],
	);

	const later = useCallback(() => setOffers(false), []);
	const skip = useCallback((version: string) => {
		skipVersion(version);
		setOffers(false);
	}, []);

	const news = launcherNews(data?.setup?.folder ?? null, data?.version ?? null, stored);
	return { checking, news, failure, check, offer: offers ? offerOf(news, skippedVersion()) : null, later, skip, open, openFailed };
}

interface Props {
	offer: NewLauncher;
	/** The version that works now. */
	own: string;
	launcher: LauncherUpdates;
}

/** Shown once at a start. Esc is "later". */
export function NewLauncherWindow({ offer: { version, trial }, own, launcher: { later, skip, open, openFailed } }: Props) {
	const { t } = useWords();
	return (
		<Question
			icon="again"
			title={t("launcher.new.title", { version })}
			stay={t("launcher.new.later")}
			go={t("launcher.open")}
			onGo={(close) => void open(version).then((opened) => opened && close())}
			more={[
				{
					word: t("launcher.new.skip"),
					onPress: (close) => {
						skip(version);
						close();
					},
				},
			]}
			form
			givesWay
			onClosed={later}
		>
			<p>{t(trial ? "launcher.new.trial" : "launcher.new.own", { version: own })}</p>
			<p>{t("launcher.new.download")}</p>
			<p>{t("launcher.new.install")}</p>
			{openFailed && (
				<p className="tone-attention" role="alert">
					{t("launcher.openFailed")}
				</p>
			)}
		</Question>
	);
}
