import { useState } from "react";
import { SUPPORT, toCopy } from "../about";
import { useWords } from "../i18n";
import type { Core } from "../project";
import { Icon } from "./icons";
import { LinkFailure, useLinks } from "./links";
import { PageHead } from "./PageHead";

/** The number and its button. The word "Copied" stays: it says which of the numbers is in the clipboard now. */
function NumberToCopy({ number, copied, onCopy }: { number: string; copied: boolean; onCopy: () => Promise<boolean> }) {
	const { t } = useWords();
	const [failed, setFailed] = useState(false);
	return (
		<>
			<p className="number">{number}</p>
			<button type="button" className="again" onClick={() => void onCopy().then((done) => setFailed(!done))}>
				{copied && <Icon name="ok" size={20} />}
				<span aria-live="polite">{t(copied ? "support.copied" : "support.copy")}</span>
			</button>
			{failed && (
				<p className="tone-attention" role="alert">
					{t("support.copyFailed")}
				</p>
			)}
		</>
	);
}

/** How to support those who make it. Nothing here depends on the folder: the page is the same without one. */
export function Support({ openLink }: { openLink: Core["openLink"] }) {
	const { lang, t } = useWords();
	const { open, failed } = useLinks(openLink);
	const [copied, setCopied] = useState<string | null>(null);

	const copy = async (id: string, number: string) => {
		setCopied(null);
		try {
			await navigator.clipboard.writeText(toCopy(number));
			setCopied(id);
			return true;
		} catch {
			return false;
		}
	};

	return (
		// As high as the window, and what does not fit scrolls inside: it asks for no height of the window (App.tsx).
		<section className="section section-fill">
			<PageHead title={t("nav.support")} subtitle={t("support.subtitle")} />
			<div className="about-panels tab-panel-scroll">
				<section className="panel card">
					<h2>
						<Icon name="support" size={28} />
						<span>{t("support.thanks")}</span>
					</h2>
					<p>{t("support.about")}</p>
				</section>
				<div className="page-cards">
					{SUPPORT.map(({ id, name, note, number }) => (
						<section key={id} className="panel support-way">
							<h3>{name[lang]}</h3>
							<p>{note[lang]}</p>
							{number === undefined ? (
								<button type="button" className="again" onClick={() => open(id)}>
									{t("support.open")}
								</button>
							) : (
								<NumberToCopy number={number} copied={copied === id} onCopy={() => copy(id, number)} />
							)}
						</section>
					))}
				</div>
				<LinkFailure failed={failed} />
			</div>
		</section>
	);
}
