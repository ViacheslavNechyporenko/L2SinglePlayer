import type { ReactNode } from "react";

export function PageHead({ title, subtitle, children }: { title: string; subtitle: string; children?: ReactNode }) {
	return (
		<div className="page-head">
			<div>
				<h1>{title}</h1>
				<p>{subtitle}</p>
			</div>
			{children}
		</div>
	);
}
