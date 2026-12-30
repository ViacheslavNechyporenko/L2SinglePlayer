// A page that broke does not take the window with it: a server newer than the launcher may send a part of another shape, and what React
// cannot draw closes everything up to the nearest guard. The other pages work on; "Show again" builds this one anew.
import { Component, type ReactNode } from "react";
import { useWords } from "../i18n";

function Broken({ onAgain }: { onAgain: () => void }) {
	const { t } = useWords();
	return (
		<section className="section">
			<div className="panel card" role="alert">
				<h2>{t("broken.title")}</h2>
				<p>{t("broken.text")}</p>
				<div className="actions">
					<button type="button" className="secondary action" onClick={onAgain}>
						<span>{t("broken.again")}</span>
					</button>
				</div>
			</div>
		</section>
	);
}

export class PageGuard extends Component<{ children: ReactNode }, { broken: boolean }> {
	override state = { broken: false };

	static getDerivedStateFromError(): { broken: boolean } {
		return { broken: true };
	}

	override render(): ReactNode {
		return this.state.broken ? <Broken onAgain={() => this.setState({ broken: false })} /> : this.props.children;
	}
}
