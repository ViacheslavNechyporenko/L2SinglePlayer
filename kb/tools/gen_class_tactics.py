"""Core 19.11c (user 19.11 quiz): kb\\class_tactics.json - the combat play of every class from the Interlude guides.

Skill NAMES per class line (from the guides, docs claude/combat_guides_2026-11-19.md) are resolved to ids through kb\\skills.json and
kept only when the class line can learn them (kb\\skill_learn.json, the class and every class it inherits). The server reads the file
at start and on //aibot reload; hand edits need no build (keep ids and the "names" next to them in step).

Usage: python kb\\tools\\gen_class_tactics.py <kb dir>
Fields of a class (all lists ordered by preference; a 3rd profession inherits its 2nd's lists, the 2nd its 1st's):
  focus      - who the enemy party kills first: 0 Bishop / Cardinal ... 6 tank (user 19.11: "по гайдам")
  heals      - own / ally single heals, fastest useful first (Vitalize-like heal-over-time is not here)
  lastHeal   - heals with own conditions (Benediction: own MP below 25 %)
  emergency  - [skill, own HP %, when] - "pvp" (a player hits it), "melee" (a melee enemy on it), "any"
  control    - the class's control that lands (sleep / trance / root / stun / mute / paralyze / mana burn / unsummon)
  openers    - by the enemy's kind (dagger, melee, tank, archer, mage, summoner, healer, any): the guide's sequence
  seals      - Overlord's mass seals for the dive into a crowd
  detarget   - daggers: skills that make the enemy lose its target (then the backstab)
  addControl - PvE: sleep / root a second monster that joined (never Trance, user 19.11; nobody at the nukers and summoners, user 25.12)
"""
import json
import sys

KINDS = ("dagger", "melee", "tank", "archer", "mage", "summoner", "healer", "any")

# Who the enemy kills first (l2vika "PvP - тактика": Bishop - other healers - Overlord - the rest; user 19.11 quiz).
FOCUS = {
    "Bishop": 0, "Cardinal": 0,
    "Cleric": 1, "Elven Oracle": 1, "Elven Elder": 1, "Eva's Saint": 1, "Shillien Oracle": 1, "Shillien Elder": 1, "Shillien Saint": 1,
    "Overlord": 2, "Dominator": 2,
    "Prophet": 4, "Hierophant": 4, "Warcryer": 4, "Doom Cryer": 4, "Orc Shaman": 4, "Sword Singer": 4, "Sword Muse": 4,
    "Bladedancer": 4, "Spectral Dancer": 4,
    "Human Knight": 6, "Paladin": 6, "Phoenix Knight": 6, "Dark Avenger": 6, "Hell Knight": 6, "Elven Knight": 6,
    "Temple Knight": 6, "Eva's Templar": 6, "Palus Knight": 6, "Shillien Knight": 6, "Shillien Templar": 6,
    "Warrior": 5, "Gladiator": 5, "Duelist": 5, "Warlord": 5, "Dreadnought": 5, "Orc Raider": 5, "Destroyer": 5, "Titan": 5,
    "Monk": 5, "Tyrant": 5, "Grand Khavatari": 5, "Scavenger": 5, "Bounty Hunter": 5, "Fortune Seeker": 5, "Artisan": 5,
    "Warsmith": 5, "Maestro": 5,
}

HEALS = ["Greater Battle Heal", "Battle Heal", "Major Heal", "Greater Heal", "Heal"]
TRANCE = ["Trance"]

# By the class name (and what its children inherit). The lists only keep what the line can learn.
P = {
    # ---- healers (user 19.11: to their own, the defender is healed, control 1-2 tries, never "fight back" with debuffs)
    "Cleric": {"heals": HEALS, "control": ["Sleep", "Dryad Root"], "openers": {"any": ["Sleep", "Dryad Root"]}, "addControl": ["Sleep"]},
    "Bishop": {"heals": HEALS, "lastHeal": ["Benediction"], "emergency": [["Celestial Shield", 30, "pvp"]],
               "control": ["Trance", "Mana Burn", "Erase", "Sleep", "Magical Backfire"],
               "openers": {"dagger": ["Trance", "Mana Burn"], "melee": ["Trance", "Mana Burn"], "tank": ["Mana Burn", "Trance"],
                           "archer": ["Trance", "Mana Burn"], "mage": ["Trance", "Mana Burn", "Magical Backfire"],
                           "summoner": ["Erase", "Trance", "Mana Burn"], "healer": ["Sleep", "Mana Burn", "Magical Backfire"],
                           "any": ["Trance", "Mana Burn"]},
               "addControl": ["Sleep"]},
    "Cardinal": {"control": ["Trance", "Mana Burn", "Erase", "Sleep", "Magical Backfire", "Mass Block Shield"],
                 "openers": {"tank": ["Mana Burn", "Mass Block Shield", "Trance"]}},
    "Elven Oracle": {"heals": HEALS, "control": ["Sleep", "Dryad Root"], "openers": {"any": ["Sleep", "Dryad Root"]}, "addControl": ["Sleep"]},
    "Elven Elder": {"heals": HEALS, "control": ["Trance", "Mana Burn", "Erase", "Sleep", "Wind Shackle"],
                    "openers": {"dagger": ["Trance", "Mana Burn", "Wind Shackle"], "melee": ["Trance", "Wind Shackle", "Mana Burn"],
                                "tank": ["Mana Burn", "Trance"], "archer": ["Trance", "Wind Shackle"], "mage": ["Trance", "Mana Burn"],
                                "summoner": ["Erase", "Trance"], "healer": ["Sleep", "Mana Burn"], "any": ["Trance", "Mana Burn"]},
                    "addControl": ["Sleep"]},
    "Eva's Saint": {"openers": {"any": ["Trance", "Block Wind Walk", "Mana Burn"]}},
    "Shillien Oracle": {"heals": HEALS, "control": ["Dryad Root", "Sleep", "Wind Shackle"], "openers": {"any": ["Dryad Root", "Wind Shackle"]},
                        "addControl": ["Sleep", "Dryad Root"]},
    "Shillien Elder": {"heals": HEALS, "control": ["Dryad Root", "Mana Burn", "Erase", "Wind Shackle"],
                       "openers": {"dagger": ["Dryad Root", "Wind Shackle", "Mana Burn"], "melee": ["Dryad Root", "Wind Shackle", "Mana Burn"],
                                   "tank": ["Mana Burn", "Dryad Root"], "archer": ["Wind Shackle", "Dryad Root"], "mage": ["Mana Burn", "Dryad Root"],
                                   "summoner": ["Erase", "Dryad Root"], "healer": ["Mana Burn", "Dryad Root"], "any": ["Dryad Root", "Mana Burn"]},
                       "addControl": ["Dryad Root"]},
    "Shillien Saint": {"openers": {"any": ["Dryad Root", "Block Shield", "Mana Burn"]}},
    # ---- buffers
    "Prophet": {"heals": HEALS, "control": ["Dryad Root", "Mana Burn", "Erase", "Word of Fear"],
                "openers": {"dagger": ["Dryad Root", "Mana Burn"], "melee": ["Dryad Root", "Mana Burn"], "tank": ["Mana Burn", "Dryad Root"],
                            "archer": ["Dryad Root"], "mage": ["Mana Burn", "Dryad Root"], "summoner": ["Erase", "Dryad Root"],
                            "healer": ["Mana Burn", "Dryad Root"], "any": ["Dryad Root", "Mana Burn"]},
                "addControl": ["Dryad Root"]},
    "Hierophant": {"openers": {"any": ["Dryad Root", "Block Wind Walk", "Block Shield", "Mana Burn"]}},
    "Orc Shaman": {"control": ["Dreaming Spirit", "Fear", "Seal of Binding"], "openers": {"any": ["Dreaming Spirit", "Fear"]},
                   "addControl": ["Dreaming Spirit"]},
    "Overlord": {"control": ["Seal of Binding", "Seal of Silence", "Seal of Suspension", "Dreaming Spirit", "Hammer Crush", "Fear"],
                 "seals": ["Seal of Binding", "Seal of Silence", "Seal of Winter", "Seal of Suspension", "Seal of Slow", "Seal of Scourge",
                           "Seal of Gloom", "Seal of Flame", "Seal of Despair", "Seal of Disease"],
                 "openers": {"melee": ["Seal of Binding", "Hammer Crush", "Steal Essence"], "dagger": ["Seal of Binding", "Hammer Crush"],
                             "mage": ["Seal of Silence", "Steal Essence"], "healer": ["Seal of Silence", "Seal of Suspension"],
                             "any": ["Seal of Winter", "Steal Essence"]},
                 "addControl": ["Dreaming Spirit"]},
    "Warcryer": {"control": ["Dreaming Spirit", "Fear", "Hammer Crush"],
                 "openers": {"melee": ["Dreaming Spirit", "Freezing Flame", "Steal Essence"], "dagger": ["Dreaming Spirit", "Hammer Crush"],
                             "mage": ["Aura Sink", "Steal Essence"], "any": ["Freezing Flame", "Steal Essence"]},
                 "addControl": ["Dreaming Spirit"]},
    "Sword Singer": {"control": ["Arrest", "Entangle", "Psycho Symphony"],
                     "openers": {"archer": ["Entangle", "Arrest"], "mage": ["Arrest", "Psycho Symphony"], "any": ["Arrest", "Entangle"]},
                     "emergency": [["Ultimate Defense", 25, "pvp"]]},
    "Sword Muse": {"openers": {"healer": ["Song of Silence", "Arrest"]}},
    "Bladedancer": {"control": ["Arrest", "Freezing Strike", "Hex", "Power Break"],
                    "openers": {"archer": ["Freezing Strike", "Arrest"], "mage": ["Freezing Strike", "Hex"], "tank": ["Hex", "Power Break"],
                                "any": ["Freezing Strike", "Hex", "Power Break"]},
                    "emergency": [["Ultimate Defense", 25, "pvp"]]},
    # ---- tanks
    "Human Knight": {"control": ["Shield Stun"], "openers": {"any": ["Shield Stun"]}, "emergency": [["Ultimate Defense", 25, "pvp"]]},
    "Paladin": {"control": ["Shield Stun", "Shackle", "Mass Shackling"], "heals": ["Holy Blessing"],
                "openers": {"archer": ["Shackle", "Shield Stun"], "mage": ["Shackle", "Shield Stun"], "any": ["Shield Stun", "Shackle"]},
                "emergency": [["Ultimate Defense", 30, "pvp"], ["Vengeance", 40, "pvp"]]},
    "Phoenix Knight": {"openers": {"any": ["Shield Stun", "Shield Slam", "Shackle"]}},
    "Dark Avenger": {"control": ["Hamstring", "Shield Stun", "Horror", "Shackle"],
                     "openers": {"dagger": ["Hamstring", "Shield Stun"], "archer": ["Hamstring", "Shield Stun"], "mage": ["Hamstring", "Shield Stun"],
                                 "melee": ["Hamstring", "Shield Stun", "Drain Health"], "any": ["Hamstring", "Shield Stun", "Drain Health"]},
                     "emergency": [["Ultimate Defense", 30, "pvp"]]},
    "Hell Knight": {"openers": {"any": ["Hamstring", "Touch of Death", "Shield Stun", "Shield Slam"]}},
    "Elven Knight": {"control": ["Entangle"], "openers": {"any": ["Entangle"]}},
    "Temple Knight": {"control": ["Entangle", "Arrest", "Shield Stun"],
                      "openers": {"archer": ["Entangle", "Arrest"], "any": ["Entangle", "Arrest", "Shield Stun"]},
                      "emergency": [["Ultimate Defense", 30, "pvp"]]},
    "Eva's Templar": {"openers": {"any": ["Entangle", "Shield Bash", "Arrest"]}},
    "Palus Knight": {"control": ["Hex"], "openers": {"any": ["Hex"]}},
    "Shillien Knight": {"control": ["Freezing Strike", "Lightning Strike", "Hex", "Power Break", "Shield Stun"],
                        "openers": {"archer": ["Freezing Strike", "Lightning Strike"], "mage": ["Lightning Strike", "Freezing Strike"],
                                    "any": ["Hex", "Freezing Strike", "Power Break"]},
                        "emergency": [["Ultimate Defense", 30, "pvp"]]},
    "Shillien Templar": {"openers": {"any": ["Hex", "Touch of Death", "Freezing Strike", "Shield Bash"]}},
    # ---- warriors
    "Warrior": {"control": ["Hammer Crush", "Stun Attack"], "openers": {"any": ["Hammer Crush"]}},
    "Gladiator": {"openers": {"archer": ["Sonic Blaster", "Hammer Crush"], "mage": ["Sonic Blaster", "Hammer Crush"],
                              "any": ["Triple Sonic Slash", "Double Sonic Slash"]},
                  "emergency": [["Lionheart", 60, "pvp"]]},
    "Duelist": {"openers": {"archer": ["Sonic Rage", "Sonic Blaster"], "mage": ["Sonic Rage", "Sonic Blaster"]}},
    "Warlord": {"control": ["Shock Stomp", "Thunder Storm", "Hammer Crush"],
                "openers": {"any": ["Shock Stomp", "Hammer Crush"]}, "emergency": [["Revival", 15, "any"], ["Lionheart", 60, "pvp"]]},
    "Orc Raider": {"control": ["Hammer Crush", "Stun Attack"], "openers": {"any": ["Hammer Crush"]}},
    "Destroyer": {"control": ["Hammer Crush"], "openers": {"any": ["Hammer Crush", "Crush of Doom"]},
                  "emergency": [["Lionheart", 100, "pvp"], ["Frenzy", 60, "any"], ["Guts", 30, "any"], ["Zealot", 30, "pvp"]]},
    "Titan": {"openers": {"any": ["Armor Crush", "Crush of Doom"]}},
    "Monk": {"control": [], "openers": {"any": []}},
    "Tyrant": {"control": ["Soul Breaker", "Cripple"],
               "openers": {"archer": ["Cripple", "Force Blaster"], "mage": ["Force Blaster", "Soul Breaker"], "any": ["Soul Breaker", "Hurricane Assault"]}},
    "Scavenger": {"control": ["Stun Attack"], "openers": {"any": ["Stun Attack"]}},
    "Bounty Hunter": {"control": ["Hammer Crush"], "openers": {"any": ["Hammer Crush"]}},
    "Fortune Seeker": {"openers": {"any": ["Armor Crush", "Hammer Crush"]}},
    "Artisan": {"control": ["Stun Attack"], "openers": {"any": ["Stun Attack"]}},
    "Warsmith": {"control": ["Hammer Crush"], "openers": {"any": ["Hammer Crush"]}},
    "Maestro": {"openers": {"any": ["Armor Crush", "Hammer Crush"]}},
    # ---- daggers (guides: Dash - lose his target - behind - Backstab - blows; Bleed on a kiter; Sand Bomb vs archers / warriors)
    "Rogue": {"openers": {"any": ["Bleed"]}, "emergency": [["Ultimate Evasion", 50, "melee"]]},
    "Treasure Hunter": {"detarget": ["Trick", "Switch", "Veil"],
                        "openers": {"archer": ["Bleed", "Sand Bomb"], "melee": ["Sand Bomb", "Bleed"], "tank": ["Bleed", "Sand Bomb"],
                                    "mage": ["Bleed"], "any": ["Bleed"]},
                        "emergency": [["Ultimate Evasion", 60, "melee"]]},
    "Adventurer": {"detarget": ["Bluff", "Trick", "Switch", "Veil"]},
    "Elven Scout": {"openers": {"any": ["Entangle", "Bleed"]}, "emergency": [["Ultimate Evasion", 50, "melee"]]},
    "Plains Walker": {"detarget": ["Trick", "Switch", "Veil"],
                      "openers": {"archer": ["Entangle", "Sand Bomb", "Bleed"], "melee": ["Entangle", "Sand Bomb"], "any": ["Entangle", "Bleed"]},
                      "emergency": [["Ultimate Evasion", 60, "melee"]]},
    "Wind Rider": {"detarget": ["Bluff", "Trick", "Switch", "Veil"]},
    "Assassin": {"openers": {"any": ["Bleed", "Poison"]}, "emergency": [["Ultimate Evasion", 50, "melee"]]},
    "Abyss Walker": {"detarget": ["Trick", "Switch", "Veil"],
                     "openers": {"archer": ["Freezing Strike", "Sand Bomb", "Bleed"], "melee": ["Hex", "Power Break", "Sand Bomb"],
                                 "tank": ["Hex", "Power Break", "Bleed"], "mage": ["Freezing Strike", "Hex"], "any": ["Hex", "Bleed"]},
                     "emergency": [["Ultimate Evasion", 60, "melee"]]},
    "Ghost Hunter": {"detarget": ["Bluff", "Trick", "Switch", "Veil"]},
    # ---- archers (guides: stun - shots - step back)
    "Hawkeye": {"control": ["Stunning Shot"], "openers": {"any": ["Stunning Shot", "Double Shot"]},
                "emergency": [["Ultimate Evasion", 60, "melee"]]},
    "Sagittarius": {"control": ["Hamstring Shot", "Stunning Shot"], "openers": {"melee": ["Hamstring Shot", "Stunning Shot"], "dagger": ["Hamstring Shot", "Stunning Shot"]}},
    "Silver Ranger": {"control": ["Entangle", "Stunning Shot"], "openers": {"melee": ["Entangle", "Stunning Shot"], "dagger": ["Stunning Shot", "Entangle"],
                                                                         "any": ["Stunning Shot", "Double Shot"]},
                      "emergency": [["Ultimate Evasion", 60, "melee"]]},
    "Moonlight Sentinel": {"openers": {"melee": ["Hamstring Shot", "Stunning Shot"], "dagger": ["Hamstring Shot", "Stunning Shot"]},
                           "emergency": [["Evade Shot", 50, "melee"]]},
    "Phantom Ranger": {"control": ["Freezing Strike", "Stunning Shot", "Hex", "Power Break"],
                       "openers": {"melee": ["Freezing Strike", "Stunning Shot", "Power Break"], "dagger": ["Stunning Shot", "Freezing Strike"],
                                   "tank": ["Hex", "Stunning Shot"], "any": ["Stunning Shot", "Hex", "Double Shot"]},
                       "emergency": [["Ultimate Evasion", 60, "melee"]]},
    "Ghost Sentinel": {"openers": {"melee": ["Hamstring Shot", "Freezing Strike"], "dagger": ["Hamstring Shot", "Stunning Shot"]},
                       "emergency": [["Evade Shot", 50, "melee"]]},
    # ---- nukers (user 25.12: "a normal mage does not sleep, in PvP or PvE - to kill is cheaper": no single Sleep here and at the summoners)
    "Human Wizard": {"control": ["Slow"], "openers": {"melee": ["Slow"], "any": []}, "addControl": []},
    "Sorcerer": {"control": ["Slow", "Curse Fear", "Cancellation"],
                 "openers": {"dagger": ["Slow", "Surrender To Fire"], "melee": ["Slow", "Surrender To Fire"], "tank": ["Slow", "Surrender To Fire"],
                             "archer": ["Surrender To Fire"], "mage": ["Surrender To Fire"], "summoner": ["Surrender To Fire"],
                             "healer": ["Surrender To Fire"], "any": ["Surrender To Fire"]},
                 "addControl": []},
    "Archmage": {"openers": {"any": ["Surrender To Fire", "Fire Vortex"], "mage": ["Surrender To Fire", "Fire Vortex"],
                             "melee": ["Slow", "Surrender To Fire", "Fire Vortex"], "dagger": ["Slow", "Surrender To Fire", "Fire Vortex"]}},
    "Necromancer": {"control": ["Silence", "Anchor", "Curse Fear", "Mass Slow"],
                    "openers": {"dagger": ["Curse Gloom", "Anchor"], "melee": ["Mass Slow", "Curse Gloom", "Anchor"],
                                "tank": ["Curse Gloom", "Anchor"], "archer": ["Curse Gloom", "Anchor"],
                                "mage": ["Curse Gloom", "Silence", "Anchor"], "summoner": ["Curse Fear", "Curse Gloom", "Silence"],
                                "healer": ["Curse Gloom", "Silence", "Anchor", "Curse Disease"], "any": ["Curse Gloom", "Silence", "Anchor"]},
                    "addControl": []},
    "Soultaker": {"openers": {"mage": ["Curse Gloom", "Curse of Doom", "Curse of Abyss", "Anchor", "Dark Vortex"],
                              "healer": ["Curse Gloom", "Curse of Doom", "Curse of Abyss", "Anchor", "Dark Vortex"],
                              "any": ["Curse Gloom", "Silence", "Curse of Abyss", "Anchor", "Dark Vortex"]}},
    "Elven Wizard": {"control": [], "openers": {"any": []}, "addControl": []},
    "Spellsinger": {"control": ["Frost Bolt", "Curse Fear", "Cancellation"],
                    "openers": {"dagger": ["Frost Bolt", "Surrender To Water"], "melee": ["Frost Bolt", "Surrender To Water"],
                                "tank": ["Frost Bolt", "Surrender To Water"], "archer": ["Surrender To Water"], "mage": ["Surrender To Water"],
                                "summoner": ["Surrender To Water"], "healer": ["Surrender To Water"], "any": ["Surrender To Water"]},
                    "addControl": []},
    "Mystic Muse": {"openers": {"any": ["Surrender To Water", "Ice Vortex"], "melee": ["Frost Bolt", "Surrender To Water", "Ice Vortex"],
                                "dagger": ["Frost Bolt", "Surrender To Water", "Ice Vortex"]}},
    "Dark Wizard": {"control": [], "openers": {"any": []}, "addControl": []},
    "Spellhowler": {"control": ["Silence", "Curse Fear", "Slow"],
                    "openers": {"dagger": ["Slow", "Surrender To Wind"], "melee": ["Slow", "Surrender To Wind"], "tank": ["Slow", "Surrender To Wind"],
                                "archer": ["Surrender To Wind"], "mage": ["Silence", "Surrender To Wind"], "summoner": ["Surrender To Wind"],
                                "healer": ["Silence", "Surrender To Wind"], "any": ["Surrender To Wind"]},
                    "addControl": []},
    "Storm Screamer": {"openers": {"any": ["Surrender To Wind", "Wind Vortex"], "mage": ["Silence", "Surrender To Wind", "Wind Vortex"],
                                   "healer": ["Silence", "Surrender To Wind", "Wind Vortex"], "summoner": ["Wind Vortex", "Surrender To Wind"]}},
    # ---- summoners (the pet fights; the owner debuffs from behind)
    "Warlock": {"control": ["Slow"], "openers": {"any": ["Arcane Disruption", "Betray"], "melee": ["Slow"], "dagger": ["Slow"]},
                "addControl": []},
    "Arcana Lord": {"openers": {"melee": ["Warrior Bane", "Slow"], "mage": ["Mage Bane", "Arcane Disruption"], "any": ["Warrior Bane", "Mage Bane"]}},
    "Elemental Summoner": {"control": ["Wind Shackle"], "openers": {"any": ["Surrender To Earth", "Betray"], "melee": ["Wind Shackle"],
                                                                            "dagger": ["Wind Shackle"]},
                           "addControl": []},
    "Elemental Master": {"openers": {"melee": ["Warrior Bane", "Wind Shackle"], "any": ["Warrior Bane", "Surrender To Earth"]}},
    "Phantom Summoner": {"control": ["Slow", "Wind Shackle"], "openers": {"any": ["Surrender To Poison", "Betray"], "melee": ["Slow"],
                                                                                  "dagger": ["Slow"]},
                         "addControl": []},
    "Spectral Master": {"openers": {"melee": ["Warrior Bane", "Slow"], "mage": ["Mage Bane"], "any": ["Warrior Bane", "Mage Bane"]}},
}


def main():
    kb = sys.argv[1]
    skills = json.load(open(f"{kb}/skills.json", encoding="utf-8"))["skills"]
    by_name = {}
    for s in skills:
        by_name.setdefault(s["name"], s["id"])
    names = {s["id"]: s["name"] for s in skills}
    learn = {c["class"]: c for c in json.load(open(f"{kb}/skill_learn.json", encoding="utf-8"))["classes"] if isinstance(c.get("class"), int)}

    def chain(cid):
        out = []
        c = learn.get(cid)
        while c is not None:
            out.append(c)
            c = learn.get(c["parent"]) if c.get("parent") is not None else None
        return out  # own class first

    warnings = []
    classes = {}
    for cid, c in sorted(learn.items()):
        line = chain(cid)
        known = {r["skill"] for k in line for r in k["skills"]}
        merged = {}
        for k in reversed(line):  # the base first, the own class last (overrides / adds)
            prof = P.get(k["name"])
            if not prof:
                continue
            for key, val in prof.items():
                if key == "openers":
                    o = merged.setdefault("openers", {})
                    for kind, seq in val.items():
                        o[kind] = seq
                else:
                    merged[key] = val

        def ids(seq, where):
            out = []
            for n in seq:
                sid = by_name.get(n)
                if sid is None:
                    warnings.append(f"{c['name']}: no skill '{n}' ({where})")
                elif sid in known and sid not in out:
                    out.append(sid)
            return out

        entry = {"name": c["name"], "focus": FOCUS.get(c["name"], 3)}
        for key in ("heals", "lastHeal", "control", "seals", "detarget", "addControl"):
            if key in merged:
                entry[key] = ids(merged[key], key)
        if "emergency" in merged:
            em = []
            for n, hp, when in merged["emergency"]:
                got = ids([n], "emergency")
                if got:
                    em.append([got[0], hp, when])
            entry["emergency"] = em
        if "openers" in merged:
            entry["openers"] = {kind: ids(seq, "openers." + kind) for kind, seq in merged["openers"].items() if kind in KINDS}
        classes[str(cid)] = entry

    used = set()
    for e in classes.values():
        for key in ("heals", "lastHeal", "control", "seals", "detarget", "addControl"):
            used.update(e.get(key, []))
        used.update(x[0] for x in e.get("emergency", []))
        for seq in e.get("openers", {}).values():
            used.update(seq)
    out = {
        "_comment": "Core 19.11c (user 19.11 quiz): the class play from the Interlude guides (claude/combat_guides_2026-11-19.md). Written by "
                    "kb\\tools\\gen_class_tactics.py, hand edits need no build (//aibot reload). Every list is ordered by preference; a skill "
                    "is only tried when its landing / hit chance on that target by the core's formula is 5 %+ (control: 1-3 tries a fight).",
        "pvpOnly": [by_name["Trance"]],
        "classes": classes,
        "names": {str(i): names[i] for i in sorted(used)},
    }
    json.dump(out, open(f"{kb}/class_tactics.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(len(classes), "classes,", len(used), "skills")
    for w in warnings:
        print("WARN", w)


if __name__ == "__main__":
    main()
