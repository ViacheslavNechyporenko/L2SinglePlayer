import { invoke, isTauri } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { useCallback, useEffect, useState, type ReactNode } from "react";
import { heightToAsk } from "./fit";
import { HiddenWindowsContext, initialLang, LangContext, saveLang, translate, type Lang } from "./i18n";
import { asksAboutMemory, saveAsksAboutMemory } from "./memory";
import { LAUNCHER, useProject, type Action, type Check, type Core } from "./project";
import { isRepair } from "./repair";
import { useReport } from "./report";
import { serverJob } from "./setup";
import { About } from "./ui/About";
import { CloseQuestion } from "./ui/CloseQuestion";
import { Diagnostics } from "./ui/Diagnostics";
import { Footer } from "./ui/Footer";
import { Home } from "./ui/Home";
import { MemoryQuestionDialog } from "./ui/MemoryQuestionDialog";
import { initialTab, Mind } from "./ui/Mind";
import { NewLauncherWindow, useLauncherUpdates } from "./ui/NewLauncher";
import { PageGuard } from "./ui/PageGuard";
import { useQuestionOpen } from "./ui/Question";
import { Settings } from "./ui/Settings";
import { Setup } from "./ui/Setup";
import { useUpdates } from "./ui/SetupUpdate";
import { SideMenu } from "./ui/SideMenu";
import { SleepAndClose, StuckQuestion } from "./ui/SleepWorld";
import { Support } from "./ui/Support";
import { TitleBar } from "./ui/TitleBar";
import { WebPage } from "./ui/WebPage";
import { minimizesToClock, saveMinimizesToClock, saveShowsServerWindows, showsServerWindows, trayWords, wakeOrder } from "./windows";
import { useWorldState } from "./worldState";

const SCREENS = ["home", "world", "mind", "settings", "setup", "diagnostics", "support", "about"] as const;
export type Screen = (typeof SCREENS)[number];

function initialScreen(): Screen {
	const asked = import.meta.env.DEV && new URLSearchParams(location.search).get("screen");
	return SCREENS.find((screen) => screen === asked) ?? "home";
}

/** Asks the core to keep the window high enough for every screen (src-tauri\src\fit.rs). Nothing to ask in a browser (development). */
function useWindowFit(): void {
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const frame = [...document.querySelectorAll(".title-bar, .footer")];
		// As high as their content whatever the window is. They stay in the page for good, so once is enough to find them. A screen of
		// tabs that scroll inside is as high as the window: it asks for nothing (styles.css ".section-fill").
		const pages = [...document.querySelectorAll(".home-block, .section:not(.section-fill)")];
		const heightOf = (element: Element) => element.getBoundingClientRect().height;
		let asked: number | null = null;
		const observer = new ResizeObserver(() => {
			const height = heightToAsk(frame.map(heightOf), pages.map(heightOf), asked);
			if (height !== null) {
				asked = height;
				void invoke("fit_window", { height });
			}
		});
		for (const element of [...frame, ...pages]) {
			observer.observe(element);
		}
		return () => observer.disconnect();
	}, []);
}

/** The core asks before the window closes while the world works (src-tauri\src\closing.rs); here the question opens and closes. */
function useCloseQuestion(openAtStart: boolean): { open: boolean; stay: () => void } {
	const [open, setOpen] = useState(openAtStart);
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const listening = listen("close-question", () => setOpen(true));
		// A page that was loaded anew has lost the question, and the core still takes it for shown: the next cross would close the
		// window without a word.
		void listening.then(() => invoke("stay"));
		return () => void listening.then((stop) => stop());
	}, []);
	const stay = useCallback(() => {
		setOpen(false);
		if (isTauri()) {
			void invoke("stay");
		}
	}, []);
	return { open, stay };
}

/** Tells the core the words of the icon by the clock and whether the servers show their windows: at the start and after every change. */
function useTray(lang: Lang, showServerWindows: boolean): void {
	useEffect(() => {
		if (isTauri()) {
			void invoke("set_tray", { words: trayWords((key, args) => translate(lang, key, args)), showServerWindows });
		}
	}, [lang, showServerWindows]);
}

/**
 * "Do not close the launcher", said while it was about to close itself. The launcher does one thing at a time: a press that comes in
 * the middle of another one is kept and goes right after it.
 */
function useKeepOpen({ busy, perform }: Check): { asked: boolean; keep: () => void } {
	const [asked, setAsked] = useState(false);
	useEffect(() => {
		if (asked && busy === null) {
			setAsked(false);
			perform({ kind: "keepOpen" });
		}
	}, [asked, busy, perform]);
	return { asked: asked || busy === "keepOpen", keep: useCallback(() => setAsked(true), []) };
}

interface Props {
	/** Another source of the answer and its mark on the screen (development only). */
	core?: Core;
	badge?: string;
	/** The question before the window closes is open from the start (development only). */
	closeQuestion?: boolean;
}

export function App({ core = LAUNCHER, badge, closeQuestion = false }: Props) {
	const [lang, setLang] = useState<Lang>(initialLang);
	const [screen, setScreen] = useState<Screen>(initialScreen);
	const [asks, setAsks] = useState(asksAboutMemory);
	const [toClock, setToClock] = useState(minimizesToClock);
	const [serverWindows, setServerWindows] = useState(showsServerWindows);
	const check = useProject(core);
	const report = useReport(core);
	const updates = useUpdates(core, check.data);
	const launcher = useLauncherUpdates(core, check.data, updates.enabled);
	const questionOpen = useQuestionOpen();
	const [mindTab, setMindTab] = useState(initialTab);
	const [onAuthorTab, setOnAuthorTab] = useState(false);
	const [memoryAsked, setMemoryAsked] = useState(0);
	// One for all screens that show the live world: a screen adds itself to `shown` and takes what it needs.
	const world = useWorldState(core, {
		shown: (screen === "settings" && onAuthorTab) || screen === "mind",
		checkedAt: check.data?.checkedAt ?? null,
		pagesOpen: check.data?.pages?.state === "open",
	});
	const { open, stay } = useCloseQuestion(closeQuestion);
	const keepOpen = useKeepOpen(check);
	useWindowFit();
	useTray(lang, serverWindows);

	useEffect(() => {
		document.documentElement.lang = lang;
	}, [lang]);

	const chooseLang = (next: Lang) => {
		saveLang(next);
		setLang(next);
	};

	const chooseAsks = (next: boolean) => {
		saveAsksAboutMemory(next);
		setAsks(next);
	};

	const chooseToClock = (next: boolean) => {
		saveMinimizesToClock(next);
		setToClock(next);
	};

	const chooseServerWindows = (next: boolean) => {
		saveShowsServerWindows(next);
		setServerWindows(next);
	};

	const start = (action: Action) => {
		if (action === "install") {
			const job = serverJob(check.data?.setup);
			setScreen(job && isRepair(job.kind) ? "diagnostics" : "setup");
		} else {
			check.perform(action === "wake" ? wakeOrder(!asks, serverWindows) : { kind: "play" });
		}
	};

	/** The pages of the works wake the world as Home does, and the course of it is seen there. */
	const wakeFromHome = () => {
		setScreen("home");
		start("wake");
	};

	/** The bot AI model has its card there. */
	const showLocalAi = () => {
		setMindTab("local");
		setScreen("mind");
	};

	/** The memory of the server has its card there. */
	const showMemory = () => {
		setMemoryAsked((times) => times + 1);
		setScreen("settings");
	};

	const wakeAnyway = (never: boolean) => {
		if (never) {
			chooseAsks(false);
		}
		check.closeQuestion();
		check.perform(wakeOrder(true, serverWindows));
	};

	const pages: Record<Screen, ReactNode> = {
		home: <Home check={check} news={updates.news} onStart={start} onMemory={showMemory} />,
		world: <WebPage check={check} />,
		mind: <Mind check={check} world={world} shown={screen === "mind"} tab={mindTab} onTab={setMindTab} onSetup={() => setScreen("setup")} />,
		settings: (
			<Settings
				check={check}
				asks={asks}
				onAsks={chooseAsks}
				windows={{ toClock, onToClock: chooseToClock, servers: serverWindows, onServers: chooseServerWindows }}
				updates={updates}
				launcher={launcher}
				onAuthor={setOnAuthorTab}
				memoryAsked={memoryAsked}
				world={world}
			/>
		),
		setup: <Setup check={check} updates={updates} launcher={launcher} onWake={wakeFromHome} onLocalAi={showLocalAi} onMemory={showMemory} />,
		diagnostics: <Diagnostics check={check} report={report} onWake={wakeFromHome} />,
		support: <Support openLink={core.openLink} />,
		about: <About check={check} openLink={core.openLink} />,
	};

	const { data, busy, perform } = check;
	const sleep = data?.sleep ?? null;
	/** One question at a time. The one the player asked for by the cross comes first: the core takes it for shown, and the next cross
	 * closes the window. The one about a game server that does not end waits behind it; it goes with the press, and it comes back if the
	 * press came to nothing. */
	const stuck = busy === null ? (sleep?.question ?? null) : null;
	let asked: ReactNode = null;
	if (open) {
		asked = <CloseQuestion state={data} waits={busy !== null} onStay={stay} onSleep={() => perform({ kind: "sleep", close: true })} onStop={() => perform({ kind: "stopLoading", close: true })} />;
	} else if (stuck) {
		asked = <StuckQuestion question={stuck} kind={sleep?.kind ?? null} onAnswer={(force) => perform({ kind: "answerStuck", force })} />;
	} else if (sleep?.closing && !keepOpen.asked) {
		asked = <SleepAndClose sleep={sleep} waits={busy !== null} onKeepOpen={keepOpen.keep} onCancel={() => perform({ kind: "cancelStop" })} />;
	}

	return (
		<LangContext value={lang}>
			<HiddenWindowsContext value={!serverWindows}>
				<div className="app">
					<TitleBar onLang={chooseLang} toClock={toClock} badge={badge} />
					<SideMenu screen={screen} onScreen={setScreen} />
					<main className="content">
						{/* All are always here, so that the window is high enough for any and the way from one to another changes nothing. */}
						{SCREENS.map((one) => (
							<div key={one} className="page" inert={screen !== one}>
								<PageGuard>{pages[one]}</PageGuard>
							</div>
						))}
					</main>
					<Footer check={check} />
					{check.question && (
						<MemoryQuestionDialog question={check.question} onCancel={check.closeQuestion} onAnyway={wakeAnyway} />
					)}
					{asked}
					{launcher.offer && data && !questionOpen && <NewLauncherWindow offer={launcher.offer} own={data.version} launcher={launcher} />}
				</div>
			</HiddenWindowsContext>
		</LangContext>
	);
}
