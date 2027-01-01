import { LINKS, PEOPLE } from "../about";
import { useWords } from "../i18n";
import type { Check, Core } from "../project";
import { Icon } from "./icons";
import { LinkFailure, useLinks } from "./links";
import { PageHead } from "./PageHead";

/** What it is, where to find help and who makes it. Nothing here depends on the folder: the page is the same without one. */
export function About({ check: { data }, openLink }: { check: Check; openLink: Core["openLink"] }) {
	const { lang, t } = useWords();
	const { open, failed } = useLinks(openLink);
	return (
		// As high as the window, and what does not fit scrolls inside: it asks for no height of the window (App.tsx).
		<section className="section section-fill">
			<PageHead title={t("nav.about")} subtitle={t("about.subtitle")} />
			<div className="about-panels tab-panel-scroll">
				<section className="panel card">
					<h2>
						<Icon name="about" size={28} />
						<span>{t("app.name")}</span>
					</h2>
					<p>{t("about.what")}</p>
					{data && (
						<p className="tone-quiet">
							{data.projectVersion ? t("about.versions", { launcher: data.version, project: data.projectVersion }) : t("about.launcherOnly", { launcher: data.version })}
						</p>
					)}
					<div className="link-buttons">
						{LINKS.map(({ id }) => (
							<button key={id} type="button" className="again" onClick={() => open(id)}>
								{t(`about.link.${id}`)}
							</button>
						))}
					</div>
					<LinkFailure failed={failed} />
				</section>
				<div className="page-cards">
					{PEOPLE.length > 0 && (
						<section className="panel">
							<h2>{t("about.people")}</h2>
							<ul>
								{PEOPLE.map(({ name, role }) => (
									<li key={name}>
										<h3>{name}</h3>
										<p>{role[lang]}</p>
									</li>
								))}
							</ul>
						</section>
					)}
					<section className="panel">
						<h2>{t("about.thanks")}</h2>
						<ul className="points">
							<li>{t("about.thanks.mobius")}</li>
							<li>{t("about.thanks.models")}</li>
							<li>{t("about.thanks.game")}</li>
						</ul>
					</section>
				</div>
			</div>
		</section>
	);
}
