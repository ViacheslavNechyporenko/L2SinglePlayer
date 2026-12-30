// The addresses of the pages "About" and "Support the project": the project, its guide, the help and the ways to support those who make
// it. They are in src\about.json, one file for the pages and for the core. A page asks by the id, so that no address that came from a page
// is ever opened.

use std::ffi::OsStr;

use serde::Deserialize;

use crate::project::Inspector;

const FILE: &str = include_str!("../../src/about.json");

#[derive(Debug, Deserialize)]
pub struct Link {
    pub id: String,
    pub url: String,
}

/// A way to support: a page, or a number to copy, which is none of the core's.
#[derive(Deserialize)]
struct Support {
    id: String,
    url: Option<String>,
}

#[derive(Deserialize)]
struct About {
    links: Vec<Link>,
    support: Vec<Support>,
}

/// All of them. The file is a part of this program, and a test reads it: it cannot be broken at the player's.
pub fn all() -> Vec<Link> {
    let About { mut links, support } = serde_json::from_str(FILE).expect("about.json is checked by the tests");
    links.extend(support.into_iter().filter_map(|Support { id, url }| Some(Link { id, url: url? })));
    links
}

impl Inspector {
    /// In the browser, whatever the folder is. Err "notALink" - no such id.
    pub fn open_link(&self, id: &str) -> Result<(), String> {
        let link = all().into_iter().find(|link| link.id == id).ok_or("notALink")?;
        self.outside.open(OsStr::new(&link.url)).map_err(|error| error.to_string())
    }
}
