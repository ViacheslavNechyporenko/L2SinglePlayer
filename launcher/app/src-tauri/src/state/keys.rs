// Keys of the words the core asks the page to show. The words live in src\i18n ("msg.<key>", "remark.<key>"); the test
// every_key_has_words of tests\project_tests.rs compares both lists.

macro_rules! word_keys {
    ($list:ident: $($name:ident = $text:literal),+ $(,)?) => {
        $(pub const $name: &str = $text;)+
        #[cfg(test)]
        pub const $list: &[&str] = &[$($text),+];
    };
}

// What a check of a component found.
word_keys! {
    MESSAGES:
    UNREADABLE = "unreadable",
    INSTALLING = "installing",
    CORE_OK = "core.ok",
    CORE_PARTS = "core.parts",
    CORE_UNFIT = "core.unfit",
    DATABASE_OK = "database.ok",
    DATABASE_NO_SERVER = "database.noServer",
    DATABASE_NOT_FINISHED = "database.notFinished",
    DATABASE_LOCAL_OK = "database.localOk",
    DATABASE_LOCAL_CREATING = "database.localCreating",
    DATABASE_LOCAL_BAD_MARK = "database.localBadMark",
    DATABASE_LOCAL_PARTS = "database.localParts",
    DATABASE_LOCAL_MOVED = "database.localMoved",
    DATABASE_LOCAL_NO_DATA = "database.localNoData",
    GEODATA_OK = "geodata.ok",
    GEODATA_FEW = "geodata.few",
    GEODATA_NONE = "geodata.none",
    GEODATA_CUT = "geodata.cut",
    BOTS_OK = "bots.ok",
    BOTS_NOT_BUILT = "bots.notBuilt",
    BOTS_BUILD_FAILED = "bots.buildFailed",
    BOTS_NO_KB = "bots.noKb",
    BOTS_CHANGED = "bots.changed",
    BOTS_NO_RECORD = "bots.noRecord",
    BOTS_RECORD_UNREADABLE = "bots.recordUnreadable",
    BOTS_RECORD_CUT = "bots.recordCut",
    BOTS_RECORD_FORMAT = "bots.recordFormat",
    BOTS_RECORD_LINE = "bots.recordLine",
    LLM_OK = "llm.ok",
    LLM_OFF = "llm.off",
    LLM_PARTS = "llm.parts",
    LLM_MODEL_PARTIAL = "llm.modelPartial",
    LLM_BIG_YES = "llm.bigYes",
    LLM_BIG_OFF = "llm.bigOff",
    LLM_BIG_NO = "llm.bigNo",
    VOICE_OK = "voice.ok",
    VOICE_PARTIAL = "voice.partial",
    VOICE_UNFINISHED = "voice.unfinished",
    VOICE_NONE = "voice.none",
    CLIENT_OK = "client.ok",
    CLIENT_OWN = "client.own",
    CLIENT_LOST = "client.lost",
    CLIENT_NONE = "client.none",
    CLIENT_NO_HOSTS = "client.noHosts",
}

// What is worth repairing although the game can be started.
word_keys! {
    REMARKS:
    REMARK_CORE_UNFIT = "coreUnfit",
    REMARK_CORE_PARTS = "coreParts",
    REMARK_GEODATA_NONE = "geodataNone",
    REMARK_GEODATA_CUT = "geodataCut",
    REMARK_GEODATA_UNREADABLE = "geodataUnreadable",
    REMARK_BOTS_STALE = "botsStale",
    REMARK_BOTS_NO_KB = "botsNoKb",
    REMARK_LLM = "llm",
    REMARK_LLM_WIZARD = "llmWizard",
}
