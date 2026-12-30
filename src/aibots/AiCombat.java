/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Fights with players like a player: fight back, call friends, help friends, heal allies, debuffs and skills, sometimes PK,
 * hunt red names. Calls the Mobius core (body file, like AiHunt / AiReflex).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.events.EventType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.mechanics.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/**
 * Player-versus-player behaviour of a bot (R4 "C", ARCHITECTURE 18).
 * <ul>
 * <li><b>Hit by a player</b> (ON_CREATURE_DAMAGE_RECEIVED on the bot's own listener container, not global): not in a duel, olympiad or
 * event. The relation drops ({@link AiPersona#onAttackedBy}), the bot decides by bravery, aggression, honor, level difference and HP:
 * fight back, or run and shout for help. Friends (party, clan, affinity &ge; {@value #FRIEND_AFFINITY}) within
 * {@value #HELP_RANGE} hear the call and join if their own character allows.</li>
 * <li><b>Fight</b> ({@link #engage}): autoplay off (auto use stays: potions, self buffs), target set, attack like Ctrl+click
 * ({@code Creature#onForcedAttack}, the same call the client's AttackRequest makes), every {@value #FIGHT_MS} ms: heal self below
 * 45% HP, a debuff the target does not have yet, a damage skill, else melee. Ends when the enemy dies, flees beyond
 * {@value #LOSE_RANGE}, enters a peace zone, or after {@value #MAX_FIGHT_MS} ms; then hunting resumes.</li>
 * <li><b>Support</b> every {@value #SUPPORT_MS} ms: heal a party member / friend below 55% HP (skills with a HEAL effect, as the core's
 * own AttackableAI and SiegeGuardAI pick them), protect a friend a player is hitting, attack a red name nearby (stance DEFENSIVE /
 * PREDATOR), and, for the PREDATOR stance, sometimes attack a weaker innocent (PK) - chance per hour from life.ini.</li>
 * <li><b>Core 17.11c (user quiz)</b>: less cowardly - fights back at courage 0.4 (was 0.55); in a fight over a place (AiRival) no running
 * unless the enemy is 10+ levels stronger, party mates always join, the fight goes on to the next enemy of the other side; a healer
 * keeps the allies above half HP, a Warcryer / Overlord their CP (The Honor of Pa'agrio, Ritual of Life, Pa'agrio's Fist), a
 * support debuffs while nobody of its side is in mortal danger, mana burn on a caster.</li>
 * <li><b>Busy with group content</b> ({@link #isGroupBusy}): event (registered or on it), siege zone, a raid boss fought by the
 * party, or an own fight: the bot does not go to town (AiTrip, AiGoals) until it is over.</li>
 * </ul>
 */
final class AiCombat
{
	private static final long SUPPORT_MS = 1000;
	private static final long FIGHT_MS = 500;
	private static final long MAX_FIGHT_MS = 180_000;
	/** Core 17.11c: a fight over a place lasts as long as the sides stand (AiRival ends it). Core 03.12 (user quiz 03.12): 5 min (was 10). */
	private static final long FEUD_FIGHT_MS = 300_000;
	/** Core 03.12 (user quiz 03.12): the party / clan helps only while the ally is losing - HP below this, or more enemies than its own. */
	static final int LOSING_HP_PCT = 50;
	/** Core 03.12: enemies and allies of the attacked one are counted this close to it. */
	private static final int LOSING_RANGE = 900;
	/** Core 03.12 (user quiz 03.12): one help call per enemy per fight (was: on every hit, every 2.5 s). */
	private static final long HELP_CALL_GAP_MS = MAX_FIGHT_MS;
	/**
	 * Core 03.12 (user quiz 03.12 "white"): a target without a flag and karma has this long to answer the first hit - no answer, the fight is
	 * over (a kill would give karma). A fight with a flagged foe ends the same way once his flag is gone.
	 */
	static final long WHITE_GRACE_MS = 8_000;
	/** Core 03.12: a white target this low is not hit at all any more - the next hit may kill it, and the kill gives karma. */
	static final int WHITE_LOW_HP_PCT = 25;
	/** Core 03.12: a white target that did not answer is not attacked first again for this long (a revenge, a duty, a fight over a place). */
	static final long WHITE_LEFT_MS = 30 * 60_000L;
	/** Core 03.12 (user quiz 03.12 "red names"): one hunt on a red name per bot in this long (was: 25 % on every check). */
	static final long RED_HUNT_GAP_MS = 30 * 60_000L;
	/** Core 03.12: a red name is "alone" with nobody of his party / clan this close to him. */
	private static final int RED_ALONE_RANGE = 1500;
	/** Core 17.11c (user quiz): courage needed to hit back (was 0.55 - the bots ran from nearly everyone). */
	private static final double FIGHT_BACK_COURAGE = 0.4;
	/** Core 17.11c (user quiz): healers keep the allies above this HP %, Warcryers / Overlords above this CP %. */
	private static final int ALLY_HP_PCT = 50;
	private static final int ALLY_CP_PCT = 50;
	/** Core 17.11c: an ally below this HP % is in mortal danger - the support heals instead of debuffing. */
	private static final int MORTAL_HP_PCT = 30;
	private static final int HELP_RANGE = 1500;
	private static final int LOSE_RANGE = 2500;
	private static final int FRIEND_AFFINITY = 25;
	private static final int SEE_RANGE = 1200;
	private static final long DECIDE_GAP_MS = 2500;
	private static final long CRY_GAP_MS = 30_000;
	private static final long PK_CHECK_MS = 60_000;

	private final AiBot _bot;
	/** Core 06.11b: self heal below this HP % (the user: "only if HP fell by more than 35%"). */
	static final int SELF_HEAL_HP = 65;
	private static final int SELF_HEAL_URGENT = 30;
	private static final long SELF_HEAL_GAP_MS = 6000;
	private volatile long _selfHealAt;
	private volatile ScheduledFuture<?> _supportTask;
	private volatile ScheduledFuture<?> _fightTask;
	private volatile ConsumerEventListener _listener;
	private volatile ConsumerEventListener _castListener;
	private volatile Creature _enemy;
	private volatile String _reason = "";
	private volatile long _fightStarted;
	private static final long BLIND_MS = 5_000;
	private static final long BLIND_SKIP_MS = 20_000;
	/** Core 27.11d: since when the siege foe is out of sight (0 - seen). */
	private volatile long _blindSince;
	/** Core 27.11d: siege foes out of sight lately - skipped for 20 s unless they hit the bot (name -> until). */
	private final Map<String, Long> _blind = new ConcurrentHashMap<>();
	private volatile long _lastDecide;
	private volatile long _lastCry;
	private volatile long _nextPkCheck;
	private volatile long _fleeUntil;
	/** Core 19.11c: the last retreat step and CP potion. */
	private volatile long _retreatAt;
	private volatile long _cpPotionAt;
	private final Map<Integer, Long> _castAt = new ConcurrentHashMap<>();
	/**
	 * Core 16.11 (16.11 run: Dimar with a sword cast Power Shot - a bow skill - at the PK Dimeth 316 times in 2.5 min, every cast refused by
	 * the core, not one hit): skill id -> {refusals in a row, not before}. A refused skill waits 15 s, 30 s, 1 min... up to 10 min; a cast
	 * that goes through clears it. The skill's own conditions (weapon kind) are checked before the cast too.
	 */
	private final Map<Integer, long[]> _refused = new ConcurrentHashMap<>();
	private static final long REFUSED_FIRST_MS = 15_000;
	private static final long REFUSED_MAX_MS = 10 * 60_000L;
	/** Phase 2b: the fight is a duel (ends with the duel, not with a death). */
	private volatile boolean _duel;
	/** Core 17.11c: the fight is one over a place (AiRival) - longer, no running, the next enemy after this one. */
	private volatile boolean _feud;
	/** Core 03.12: the fight is the PREDATOR's own PK decision - the only one that goes on against a white target. */
	private volatile boolean _pk;
	/** Core 03.12: since when the foe of this fight is white (0 - flagged / red / no karma for a kill). */
	private volatile long _whiteSince;
	/** Core 03.12: the foe of this fight was seen flagged / red - when he turns white the fight ends at once (no grace). */
	private volatile boolean _foeAnswered;
	private volatile long _whiteRefusedLog;
	/** Core 03.12: white targets that did not answer the first hit (name -> not attacked first until). */
	private final Map<String, Long> _whiteLeft = new ConcurrentHashMap<>();
	/** Core 03.12: enemies this bot already called its party / clan against (name -> when) - one call per fight. */
	private final Map<String, Long> _helpCalled = new ConcurrentHashMap<>();
	/** Core 03.12: the next hunt on a red name not before this. */
	private volatile long _nextRedHunt;
	/** Phase 2b: aggro skills of the knights (Aggression, Aura of Hate, Tribunal, Judgment) - pull a mob off a healer / mage. */
	private static final int[] AGGRO_SKILLS =
	{
		28,
		400,
		401,
		18
	};
	private static final long PEEL_GAP_MS = 1500;
	private static final int PEEL_RANGE = 900;
	private volatile long _peelAt;

	AiCombat(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String message)
	{
		AiDebugLog.log(_bot.getName(), "PVP", message);
	}

	// ---------------------------------------------------------------- start / stop

	/** Called by AiBot.spawn: own damage listener + support reflex. */
	synchronized void start(Player player)
	{
		stop(player);
		final Consumer<OnCreatureDamageReceived> onDamage = this::onDamage;
		_listener = new ConsumerEventListener(player, EventType.ON_CREATURE_DAMAGE_RECEIVED, onDamage, this);
		player.addListener(_listener);
		_castListener = AiHuntSkills.listener(player, this); // ADR-0132: the casts of the hunt for the KILL line.
		player.addListener(_castListener);
		_nextPkCheck = System.currentTimeMillis() + PK_CHECK_MS + Rnd.get(60_000);
		_supportTask = ThreadPool.scheduleAtFixedRate(this::support, SUPPORT_MS + Rnd.get(500), SUPPORT_MS);
	}

	/** Called by AiBot.despawn. */
	synchronized void stop(Player player)
	{
		if (_supportTask != null)
		{
			_supportTask.cancel(false);
			_supportTask = null;
		}
		endFight("stopped", false);
		if ((player != null) && (_listener != null))
		{
			player.removeListener(_listener);
		}
		if ((player != null) && (_castListener != null))
		{
			player.removeListener(_castListener);
		}
		_castListener = null;
		AiHuntSkills.forget(_bot.getName());
		_listener = null;
	}

	// ---------------------------------------------------------------- queries

	boolean isFighting()
	{
		return _enemy != null;
	}

	/** Core 26.11 (sieges): who the bot fights now, or {@code null}. */
	Creature enemy()
	{
		return _enemy;
	}

	/** 06.11 (AiMeet): the fight is with a monster (helping a partner) - the hunt's panic still applies. */
	boolean isFightingMonster()
	{
		final Creature enemy = _enemy;
		return (enemy != null) && enemy.isMonster();
	}

	/** 06.11: the fight is dropped (the bot runs away when about to die). */
	void abandon(String why)
	{
		endFight(why, false, false);
	}

	/** Event, siege, raid of the party or an own fight: the bot must not go to town now. */
	boolean isGroupBusy()
	{
		final Player me = _bot.getPlayer();
		if (me == null)
		{
			return false;
		}
		if ((_enemy != null) || me.isOnEvent() || me.isRegisteredOnEvent() || me.isInsideZone(ZoneId.SIEGE) || me.isInOlympiadMode())
		{
			return true;
		}
		if (me.isInParty())
		{
			for (Player m : me.getParty().getMembers())
			{
				if ((m.getTarget() instanceof Creature c) && c.isRaid() && !c.isAlikeDead() && (m.calculateDistance3D(me) < 3000))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Words for the persona / debug: what the busy reason is. */
	String busyText()
	{
		final Player me = _bot.getPlayer();
		if (me == null)
		{
			return "";
		}
		if (_enemy != null)
		{
			return "бьёшься с " + _enemy.getName() + " (" + _reason + ")";
		}
		if (me.isOnEvent() || me.isRegisteredOnEvent())
		{
			return "участвуешь в турнире (ивент)";
		}
		if (me.isInsideZone(ZoneId.SIEGE))
		{
			return "на осаде";
		}
		return isGroupBusy() ? "отряд бьёт рейд-босса" : "";
	}

	// ---------------------------------------------------------------- hit by someone

	private void onDamage(OnCreatureDamageReceived event)
	{
		final Player me = _bot.getPlayer();
		final Creature attacker = event.getAttacker();
		if ((me == null) || (attacker == null) || me.isDead() || (event.getDamage() <= 0))
		{
			return;
		}
		final Player enemy = attacker.isPlayable() ? attacker.asPlayer() : null;
		if ((enemy == null) && attacker.isMonster() && _bot.isReadingEscape() && !_bot.escapeFirm() && (_enemy == null))
		{
			// User 18.11: a monster hits the bot reading SoE / /unstuck with HP to spare - it fights back, the reading is broken.
			final Creature monster = attacker;
			ThreadPool.execute(() -> engage(monster, "отбивается от " + monster.getName()));
			return;
		}
		final AiGoals.Mode mode = _bot.getGoals().getMode();
		if ((enemy == null) && attacker.isMonster() && (_enemy == null) && ((mode == AiGoals.Mode.STAY) || (mode == AiGoals.Mode.SIT)) && !me.isInsideZone(ZoneId.PEACE) && AiCompanion.serving(_bot))
		{
			// Companion (09.12, owner quiz): waiting on service she answers the monster that hits her (an ordinary bot in STAY does not);
			// engage, not fightBack: one fight and endFight re-applies STAY / SIT - fightBack turns the hunt (autoplay) on and stays hunting.
			final Creature monster = attacker;
			ThreadPool.execute(() ->
			{
				_bot.stand();
				engage(monster, "отбивается от " + monster.getName());
			});
			return;
		}
		if ((enemy == null) || (enemy == me) || me.isInDuel() || me.isInOlympiadMode() || (me.isOnEvent() && enemy.isOnEvent()))
		{
			return;
		}
		if (AiLimits.expected(me, enemy))
		{
			return; // Core 26.11c (user quiz 26.11): the drain under the limits it asked for - no attack, no grudge, no help call.
		}
		if (AiCursed.truce(me, enemy))
		{
			return; // ADR-0111: a stray hit of another hunter of the cursed weapon - no answer, no grudge, no help call.
		}
		final boolean enemyIsBot = AiBotManager.getInstance().isBot(enemy);
		final boolean fresh = _bot.getPersona().onAttackedBy(enemy.getName(), enemyIsBot);
		if (fresh)
		{
			_bot.event("attacked", enemy.getName() + " напал на меня" + (enemy.getKarma() > 0 ? " (у него красное имя)" : ""));
			// Core 20.11: attacks and deaths at one place gather into one brawl event (AiChronicle.noteAttack / noteDeath).
			AiChronicle.noteAttack(_bot.getName(), clanName(me), enemy.getName(), clanName(enemy), _bot.placeName(), enemy.getName() + " напал на " + _bot.getName() + (_bot.placeName().isEmpty() ? "" : " у " + _bot.placeName()));
			if (dbg())
			{
				dbg("ATTACKED by " + enemy.getName() + " Lv" + enemy.getLevel() + (enemyIsBot ? " (bot)" : " (player)") + " dmg " + (int) event.getDamage() + (event.getSkill() != null ? " skill " + event.getSkill().getName() : "") + ", my HP " + me.getCurrentHpPercent() + "%, affinity now " + _bot.getPersona().affinity(enemy.getName()));
			}
		}
		final long now = System.currentTimeMillis();
		if (own(me, enemy))
		{
			ownHit(me, enemy, fresh); // Core 26.11c (user quiz 26.11 "свои"): its own side is never a target - not even hitting it.
			return;
		}
		if ((_enemy == enemy) || ((now - _lastDecide) < DECIDE_GAP_MS))
		{
			return;
		}
		_lastDecide = now;
		ThreadPool.execute(() -> decide(me, enemy));
	}

	/**
	 * Core 04.12 (user quiz 04.12: "a monster aggroed on the pet and hits it, the whole group stands and watches; the pet runs away - the
	 * pet, its master and the group must fight back whoever attacks: a monster, a bot or a player"): a player (or his pet) hits this bot's
	 * pet (AiHunt.defendPets) - it is taken as an attack on the bot: the same decision (fight back or run, the help call, the white rules).
	 */
	void petAttackedBy(Player enemy)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (enemy == null) || me.isDead() || enemy.isDead() || (enemy == me) || me.isInDuel() || me.isInOlympiadMode() || (me.isOnEvent() && enemy.isOnEvent()))
		{
			return;
		}
		if (AiLimits.expected(me, enemy) || own(me, enemy) || AiCursed.truce(me, enemy))
		{
			return; // Its own side / a drainer on request / another hunter of the cursed weapon (ADR-0111): no fight over the pet.
		}
		final boolean enemyIsBot = AiBotManager.getInstance().isBot(enemy);
		if (_bot.getPersona().onAttackedBy(enemy.getName(), enemyIsBot))
		{
			_bot.event("attacked", enemy.getName() + " напал на моего питомца");
			if (dbg())
			{
				dbg("PET ATTACKED by " + enemy.getName() + " Lv" + enemy.getLevel() + (enemyIsBot ? " (bot)" : " (player)") + " - taken as an attack on me, my HP " + me.getCurrentHpPercent() + "%");
			}
		}
		final long now = System.currentTimeMillis();
		if ((_enemy == enemy) || ((now - _lastDecide) < DECIDE_GAP_MS))
		{
			return;
		}
		_lastDecide = now;
		ThreadPool.execute(() -> decide(me, enemy));
	}

	/**
	 * Core 26.11c (user quiz 26.11 "свои": "a party member, a clanmate, an ally - never a target, a duel is the exception"): the two are of
	 * one side - the same party, clan or alliance - and not in one duel, the Olympiad or an event with each other.
	 */
	static boolean own(Player a, Player b)
	{
		if ((a == null) || (b == null) || (a == b))
		{
			return false;
		}
		if ((a.isInDuel() && b.isInDuel() && (a.getDuelId() == b.getDuelId())) || (a.isInOlympiadMode() && b.isInOlympiadMode()) || (a.isOnEvent() && b.isOnEvent()))
		{
			return false;
		}
		return (a.isInParty() && (a.getParty() == b.getParty())) || ((a.getClanId() > 0) && (a.getClanId() == b.getClanId())) || ((a.getAllyId() > 0) && (a.getAllyId() == b.getAllyId()));
	}

	/** Core 26.11c: one of its own side hits it - no fight back, no help call; a word, and away when it gets dangerous. */
	private void ownHit(Player me, Player mate, boolean fresh)
	{
		if (fresh)
		{
			if (dbg())
			{
				dbg("OWN SIDE " + mate.getName() + " hits me (" + (me.isInParty() && (me.getParty() == mate.getParty()) ? "party" : me.getClanId() == mate.getClanId() ? "clan" : "alliance") + ") - no fight back, my HP " + me.getCurrentHpPercent() + "%");
			}
			AiSocial.say(me, ChatType.GENERAL, pick(mate.getName() + ", ты чего? Свои же!", "Эй, " + mate.getName() + ", я свой!", mate.getName() + ", полегче — своих бьёшь."));
		}
		if ((me.getCurrentHpPercent() < 50) && !isFleeing() && (_enemy == null))
		{
			flee(me, mate);
		}
	}

	private static String pick(String... lines)
	{
		return lines[Rnd.get(lines.length)];
	}

	/** Fight back or run, by character and odds. */
	private void decide(Player me, Player enemy)
	{
		if (me.isDead() || enemy.isDead())
		{
			return;
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		if (AiSiege.busy(_bot) && AiSiegeWar.sealRun(_bot, me))
		{
			// Core 27.11i (user quiz 27.11, round 9): the leader on his run to the seal neither hits back nor runs away - he calls his
			// squad (the help call) and runs on.
			callForHelp(me, enemy);
			return;
		}
		final int levelDiff = enemy.getLevel() - me.getLevel();
		final double hp = me.getCurrentHpPercent() / 100.0;
		// Courage: character + odds. An orc's honor forbids running; a coward runs from anyone much stronger.
		double courage = (t.bravery() * 0.6) + (t.aggression() * 0.3) + (("ORC".equals(_bot.getPersona().race()) ? t.honor() : 0) * 0.3) + (hp * 0.4) - (Math.max(0, levelDiff) * 0.06) + (Math.max(0, -levelDiff) * 0.03);
		if ("PEACEFUL".equals(_bot.getCareer().stance()))
		{
			courage -= 0.15;
		}
		// Phase 2b (user): in a party even a coward fights back - the party stands together.
		final int mates = partyMatesNear(me, 900);
		if (mates > 0)
		{
			courage += 0.25 + (0.05 * mates);
		}
		// Core 18.11c (user quiz: "bots a bit sturdier"): pressed by a cruel clan, a war enemy, clanmates near - braver; called the clan.
		courage += AiClanRecruit.courageBonus(me, enemy);
		// Core 03.12 (user quiz 03.12): the clan is called only while the bot is losing (was: below 70 % HP on any fight).
		if ((me.getClan() != null) && losing(me) && (enemy.getClanId() != me.getClanId()) && !AiSiege.busy(_bot))
		{
			AiClanRecruit.callClan(_bot, enemy, "напал" + (me.getClan().isAtWarWith(enemy.getClanId()) ? " враг по вару" : ""));
		}
		// Phase 2b: it offered him a PvP («пвп по флагу?») - his first hit is the answer.
		final boolean accepted = _bot.getPvp().challenged(enemy.getName());
		// Core 17.11c (user quiz): a fight over a place - no running unless he is 10+ levels stronger; and less cowardly anyway.
		final boolean feud = AiRival.enemies(me, enemy);
		final boolean fight = accepted || (feud && (levelDiff < AiRival.LEVEL_GAP)) || (courage >= FIGHT_BACK_COURAGE);
		if (accepted)
		{
			_bot.getPvp().challengeTaken(enemy);
		}
		if (dbg())
		{
			dbg("DECIDE vs " + enemy.getName() + ": courage " + String.format("%.2f", courage) + " (bravery " + t.bravery() + ", aggression " + t.aggression() + ", level diff " + levelDiff + ", HP " + (int) (hp * 100) + "%) -> " + (fight ? "FIGHT BACK" : "RUN and call for help"));
		}
		cry(me, enemy, fight);
		callForHelpOnce(me, enemy);
		if (_bot.isEscaping() && (!fight || _bot.escapeFirm()))
		{
			// User 18.11 (quiz «по ситуации»): running from death, or not daring to fight - the scroll is the way out, it reads on.
			if (dbg())
			{
				dbg("DECIDE: reading " + _bot.escapeText() + " - goes on reading (" + (fight ? "HP low" : "runs") + ")");
			}
			return;
		}
		if (fight && feud)
		{
			_bot.getRival().fightWhenFree(enemy, "бьётся за место охоты с " + enemy.getName()); // The monsters on it first.
		}
		else if (fight)
		{
			engage(enemy, "отбивается от " + enemy.getName());
		}
		else
		{
			flee(me, enemy);
		}
	}

	/** A short cry in the near chat (in the character's manner), at most every 30 s. */
	private void cry(Player me, Player enemy, boolean fight)
	{
		final long now = System.currentTimeMillis();
		if ((now - _lastCry) < CRY_GAP_MS)
		{
			return;
		}
		_lastCry = now;
		final AiPersona p = _bot.getPersona();
		final int swearing = p.traits().swearing();
		final String name = enemy.getName();
		final String[] lines;
		if (fight)
		{
			lines = switch (p.race())
			{
				case "ORC" -> swearing >= 2 ? new String[]
				{
					"Ну всё, " + name + ", тебе пиздец! Слава Паагрио!",
					name + ", сука, огонь Паагрио сожжёт тебя!"
				} : new String[]
				{
					"Слава Паагрио! Ты пожалеешь, " + name + "!",
					"Честный бой, " + name + "? Получай!"
				};
				case "DARK_ELF" -> new String[]
				{
					"Ошибка, " + name + ". Шилен заберёт тебя.",
					swearing >= 1 ? "Зря ты это, " + name + ", блядь. Очень зря." : "Зря ты это сделал, " + name + "."
				};
				case "ELF" -> new String[]
				{
					"Ты поднял руку на дитя Евы, " + name + ". Защищайся.",
					"Уходи, " + name + ", пока песня не стала реквиемом."
				};
				case "DWARF" -> new String[]
				{
					swearing >= 1 ? "Ах ты ж, " + name + ", сейчас молотом по башке, ёпт!" : "Мафр свидетель, " + name + ", сам напросился!",
					"Счёт выставлю, " + name + ", кровью!"
				};
				default -> new String[]
				{
					swearing >= 2 ? name + ", ты охуел? Ну держись!" : name + ", ты что творишь?! Ну держись!",
					"Да хранит меня Эйнхазад, а тебя — никто, " + name + "!"
				};
			};
		}
		else
		{
			lines = new String[]
			{
				swearing >= 1 ? "Помогите, " + name + " меня убивает, блять!" : "Помогите! " + name + " напал на меня!",
				"Кто рядом — на помощь! " + name + " бьёт!"
			};
		}
		AiSocial.say(me, ChatType.GENERAL, lines[Rnd.get(lines.length)]);
	}

	/**
	 * Core 03.12 (user quiz 03.12: "only the party and the clan, only while the ally is losing; one call per fight, not on every hit"): the
	 * call goes out when the bot is losing ({@link #losing(Player)}) and at most once per enemy in {@value #HELP_CALL_GAP_MS} ms. A siege or a
	 * raid keeps its own rules (the call as before).
	 */
	private void callForHelpOnce(Player me, Player enemy)
	{
		if (AiSiege.busy(_bot) || AiRaid.busy(_bot))
		{
			callForHelp(me, enemy);
			return;
		}
		if (!losing(me))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final String k = enemy.getName().toLowerCase();
		final Long last = _helpCalled.get(k);
		if ((last != null) && ((now - last) < HELP_CALL_GAP_MS))
		{
			return;
		}
		_helpCalled.values().removeIf(t -> (now - t) > HELP_CALL_GAP_MS);
		_helpCalled.put(k, now);
		if (dbg())
		{
			dbg("HELP CALL vs " + enemy.getName() + ": losing (HP " + me.getCurrentHpPercent() + "%) - the party and the clan around are called once");
		}
		callForHelp(me, enemy);
	}

	/** Core 03.12 (user quiz 03.12): the side that helps - the same party or the same clan (not the alliance, not a friend). */
	static boolean helpSide(Player a, Player b)
	{
		if ((a == null) || (b == null) || (a == b))
		{
			return false;
		}
		return (a.isInParty() && (a.getParty() == b.getParty())) || ((a.getClanId() > 0) && (a.getClanId() == b.getClanId()));
	}

	/** Core 03.12 (pure): the attacked one is losing - HP below {@value #LOSING_HP_PCT} %, or more enemies on its side than its own. */
	static boolean losing(int hpPct, int enemies, int allies)
	{
		return (hpPct < LOSING_HP_PCT) || (enemies > allies);
	}

	/**
	 * Core 03.12: {@code friend} is losing - players hitting it or its party / clan within {@value #LOSING_RANGE} against its party / clan
	 * standing there (itself included).
	 */
	static boolean losing(Player friend)
	{
		if (friend == null)
		{
			return false;
		}
		int enemies = 0;
		int allies = 1;
		for (Player p : World.getVisibleObjectsInRange(friend, Player.class, LOSING_RANGE))
		{
			if ((p == friend) || p.isDead())
			{
				continue;
			}
			if (helpSide(friend, p))
			{
				allies++;
			}
			else if ((p.isAttackingNow() || p.isCastingNow()) && (p.getTarget() instanceof Player t) && ((t == friend) || helpSide(friend, t)))
			{
				enemies++;
			}
		}
		return losing(friend.getCurrentHpPercent(), enemies, allies);
	}

	/**
	 * Core 03.12 (pure; user quiz 03.12 "white"): killing such a target gives karma - no PvP flag, no karma, no war both ways, not in a PvP
	 * zone and not both in a siege zone.
	 */
	static boolean white(int karma, int pvpFlag, boolean mutualWar, boolean noKarmaZone)
	{
		return (karma == 0) && (pvpFlag == 0) && !mutualWar && !noKarmaZone;
	}

	/** Core 03.12: the kill of {@code foe} by {@code me} would give karma (as Player#onKillUpdatePvPKarma decides it). */
	static boolean white(Player me, Player foe)
	{
		if ((me == null) || (foe == null) || foe.isInOlympiadMode() || (me.isInDuel() && foe.isInDuel()) || (me.isOnEvent() && foe.isOnEvent()))
		{
			return false;
		}
		if (me.isCursedWeaponEquipped())
		{
			return false; // Core 04.12: a kill by the holder of a cursed weapon gives no karma (Player#onKillUpdatePvPKarma) - AiCursed.
		}
		final boolean war = AiClanCore.warFoes(me, foe); // ADR-0058 (owner quiz 13.12): as the core - no war with an academy pupil on either side.
		final boolean zone = me.isInsideZone(ZoneId.PVP) || foe.isInsideZone(ZoneId.PVP) || (me.isInsideZone(ZoneId.SIEGE) && foe.isInsideZone(ZoneId.SIEGE));
		return white(foe.getKarma(), foe.getPvpFlag(), war, zone);
	}

	/** Core 03.12: {@code target} did not answer this bot's first hit lately and is white still - no new first hit (AiClanDuty ends on it). */
	boolean leftWhite(Player target)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (target == null))
		{
			return false;
		}
		final Long until = _whiteLeft.get(target.getName().toLowerCase());
		return (until != null) && (until > System.currentTimeMillis()) && white(me, target);
	}

	/** Friends nearby hear the call and decide themselves. */
	private void callForHelp(Player me, Player enemy)
	{
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player op = other.getPlayer();
			if ((other == _bot) || (op == null) || !other.isSpawned() || op.isDead() || (op.calculateDistance3D(me) > HELP_RANGE) || (op == enemy))
			{
				continue;
			}
			if (other.getCombat().isFriendOf(op, me))
			{
				other.getCombat().helpFriend(me, enemy);
			}
		}
	}

	/** Party, clan, or affinity at least {@value #FRIEND_AFFINITY} (and not a grudge). */
	boolean isFriendOf(Player me, Player other)
	{
		if ((me.getParty() != null) && (me.getParty() == other.getParty()))
		{
			return true;
		}
		if ((me.getClanId() > 0) && (me.getClanId() == other.getClanId()))
		{
			return true;
		}
		return _bot.getPersona().affinity(other.getName()) >= FRIEND_AFFINITY;
	}

	/** Core 27.11i: on a siege duty a friend of another party is helped within this distance only. */
	private static final int SIEGE_HELP_RANGE = 600;

	/** A friend asked for help against {@code enemy}: join if the character allows and the enemy is not a friend too. */
	void helpFriend(Player friend, Player enemy)
	{
		final Player me = _bot.getPlayer();
		final boolean mate = (me != null) && me.isInParty() && (me.getParty() == friend.getParty());
		if ((me != null) && AiSiege.busy(_bot) && ((AiSiege.fightBlock(_bot, me, enemy) != null) || AiSiegeWar.sealRun(_bot, me) || (!mate && (me.calculateDistance2D(friend) > SIEGE_HELP_RANGE))))
		{
			// Core 27.11i: a siege duty answers only the siege's enemy, and only its party or a friend within the range (the test of 27.11
			// 18:33: the artifact's defenders ran 1000+ out of the hall "защищает X от Y"); the leader running to the seal - nobody.
			return;
		}
		if ((me == null) || me.isDead() || (_enemy != null) || own(me, enemy) || AiLimits.isDrainer(enemy) || AiLimits.expected(friend, enemy) || AiSiegeWar.holdsGate(_bot) || isFriendOf(me, enemy) && !(mate && (enemy.getParty() != me.getParty())) || !mate && "PEACEFUL".equals(_bot.getCareer().stance()) && (_bot.getPersona().traits().bravery() < 0.6) || friend.isInDuel() || enemy.isInDuel())
		{
			return;
		}
		if (AiCursed.truce(me, enemy) || AiCursed.holderAlone(friend, enemy))
		{
			return; // ADR-0111: the hunters of a cursed weapon keep a truce; the holder fights them alone.
		}
		// Core 03.12 (user quiz 03.12): out of a siege / raid only the party and the clan help - a friend of another clan stays out.
		final boolean squad = AiSiege.busy(_bot) || AiRaid.busy(_bot);
		if (!squad && !mate && !helpSide(me, friend))
		{
			return;
		}
		if (mate && AiRival.enemies(friend, enemy))
		{
			AiRival.join(me, friend); // Core 17.11c (user quiz): a fight over the place - the whole party joins, no doubts.
			if (dbg())
			{
				dbg("HELP call from " + friend.getName() + " against " + enemy.getName() + ": a fight over the place -> HELPS");
			}
			_bot.getRival().fightWhenFree(enemy, "защищает " + friend.getName() + " в бою за место охоты");
			return;
		}
		if (!squad && !losing(friend))
		{
			return; // Core 03.12 (user quiz 03.12): the ally holds its own - no new fighter, no new chain.
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		// Phase 2b (user): a party member under attack - the whole party hits back, cowards too.
		final double will = (t.honor() * 0.4) + (t.bravery() * 0.4) + (Math.min(100, _bot.getPersona().affinity(friend.getName())) / 200.0) - (Math.max(0, enemy.getLevel() - me.getLevel()) * 0.05) + (mate ? 0.45 : 0);
		if (dbg())
		{
			dbg("HELP call from " + friend.getName() + " against " + enemy.getName() + ": will " + String.format("%.2f", will) + (will >= 0.45 ? " -> HELPS" : " -> stays out"));
		}
		if (will >= 0.45)
		{
			_bot.getPersona().adjust(enemy.getName(), -15, -10, "напал на моего друга " + friend.getName());
			_bot.getPersona().adjust(friend.getName(), 4, 4, null);
			engage(enemy, "защищает " + friend.getName() + " от " + enemy.getName());
		}
	}

	/**
	 * Asked from chat (the model decided "fight" after an insult) or by a player's command: attack {@code target} if the place
	 * and the character allow it.
	 * @return why not, or {@code null} when the fight started
	 */
	String requestFight(Player target, String reason)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || (target == null) || target.isDead())
		{
			return "некого бить";
		}
		if (me.isInsideZone(ZoneId.PEACE) || target.isInsideZone(ZoneId.PEACE))
		{
			return "в городе драться нельзя — стража";
		}
		if (me.calculateDistance3D(target) > SEE_RANGE)
		{
			return "он далеко";
		}
		if (own(me, target))
		{
			return "это свой"; // Core 26.11c (user quiz 26.11): party, clan, alliance - never.
		}
		if (isFriendOf(me, target) && (_bot.getPersona().affinity(target.getName()) > 0))
		{
			return "это друг";
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		final boolean orcHonor = "ORC".equals(_bot.getPersona().race()) && (t.honor() >= 0.6);
		if ((t.aggression() < 0.5) && !orcHonor)
		{
			return "не тот характер, чтобы лезть в драку";
		}
		if ((target.getLevel() - me.getLevel()) > (t.bravery() >= 0.75 ? 8 : 4))
		{
			return "он намного сильнее";
		}
		engage(target, reason);
		return null;
	}

	// ---------------------------------------------------------------- fight

	/** Starts (or switches) a fight with {@code enemy}. */
	synchronized void engage(Creature enemy, String reason)
	{
		engage(enemy, reason, false);
	}

	/** ADR-0055, the rule (pure): a fight with a player (or its pet) cannot go on while the bot itself stands in a peace zone; a monster is still fought. */
	static boolean peaceBars(boolean enemyPlayable, boolean mePeace)
	{
		return enemyPlayable && mePeace;
	}

	/** @param pk the PREDATOR's own PK decision ({@link #huntRedOrPk}) - the only fight that goes on against a white target (Core 03.12) */
	private synchronized void engage(Creature enemy, String reason, boolean pk)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || (enemy == null) || enemy.isDead() || (_enemy == enemy))
		{
			return;
		}
		if (enemy.isInsideZone(ZoneId.PEACE) || me.isInsideZone(ZoneId.PEACE))
		{
			return;
		}
		final Player foe = enemy.isPlayable() ? enemy.asPlayer() : null;
		if (AiSiege.busy(_bot) && AiSiegeWar.sealRun(_bot, me))
		{
			// Core 27.11i (user quiz 27.11, round 9: "the leader does not fight, his squad round him"): the attacking leader on the way to
			// the seal answers no hit and helps nobody - his squad and the other squads take them.
			if (dbg())
			{
				dbg("ENGAGE REFUSED " + enemy.getName() + " - прорыв к печати (" + reason + ")");
			}
			return;
		}
		final String siegeBlock = (foe != null) && AiSiege.busy(_bot) ? AiSiege.fightBlock(_bot, me, foe) : null;
		if (siegeBlock != null)
		{
			if (dbg())
			{
				dbg("ENGAGE REFUSED " + foe.getName() + " - siege duty: " + siegeBlock + " (" + reason + ")"); // Core 27.11
			}
			return;
		}
		final boolean hitsMe = (foe != null) && (foe.getTarget() == me) && (foe.isAttackingNow() || foe.isCastingNow());
		if ((foe != null) && !pk && !hitsMe && leftWhite(foe))
		{
			// Core 03.12 (user quiz 03.12 "white"): he did not answer the first hit and has no flag - no second first hit (a duty, a revenge).
			final long now = System.currentTimeMillis();
			if (dbg() && ((now - _whiteRefusedLog) > 60_000))
			{
				_whiteRefusedLog = now;
				dbg("ENGAGE REFUSED " + foe.getName() + " - he did not answer the first hit and is white (no flag, no karma): a kill would give karma (" + reason + ")");
			}
			return;
		}
		final Long blind = foe == null ? null : _blind.get(foe.getName());
		if ((blind != null) && (blind > System.currentTimeMillis()) && !hitsMe && AiSiege.busy(_bot))
		{
			return; // Core 27.11d: out of sight a moment ago - another foe (a refusal without a log line: it comes every second).
		}
		// Core 27.11d (user quiz 27.11 "the clans not in a siege keep out of it"): a war, a revenge, a help call does not take a bot into a siege
		// its clan is not in - only the one hitting it.
		final String outsider = (foe != null) && !AiSiege.busy(_bot) && !hitsMe ? AiSiege.outsider(me, foe) : null;
		if (outsider != null)
		{
			if (dbg())
			{
				dbg("ENGAGE REFUSED " + foe.getName() + " - " + outsider + " (" + reason + ")");
			}
			return;
		}
		final String postBlock = (foe != null) && AiSiege.busy(_bot) ? AiSiegeDefence.refuse(_bot, me, foe) : null;
		if (postBlock != null)
		{
			if (dbg())
			{
				dbg("ENGAGE REFUSED " + foe.getName() + " - " + postBlock + " (" + reason + ")"); // Core 27.11c: the siege post's leash.
			}
			return;
		}
		if ((foe != null) && (own(me, foe) || AiLimits.isDrainer(foe)))
		{
			// Core 26.11c (user quiz 26.11 "свои"): a party member, a clanmate, an ally is never a target (whatever called the fight: a duty, a
			// raid brawl, a focus); a drainer of a Destroyer neither - it hits on his request.
			if (dbg())
			{
				dbg("ENGAGE REFUSED " + foe.getName() + " - " + (own(me, foe) ? "own side" : "drains a Destroyer on request") + " (" + reason + ")");
			}
			return;
		}
		if ((foe != null) && AiCursed.truce(me, foe))
		{
			if (dbg())
			{
				dbg("ENGAGE REFUSED " + foe.getName() + " - both hunt the holder of the cursed weapon (" + reason + ")"); // ADR-0111
			}
			return;
		}
		if (_bot.isEscaping())
		{
			if (_bot.escapeFirm())
			{
				return; // User 18.11: running from death - reads to the end.
			}
			_bot.breakEscape(reason); // User 18.11: fights back - the reading is broken, no teleport.
		}
		_enemy = enemy;
		_reason = reason;
		_duel = false;
		_feud = false;
		_pk = pk;
		_whiteSince = 0;
		_foeAnswered = false;
		_fightStarted = System.currentTimeMillis();
		_blindSince = 0;
		_fleeUntil = 0;
		_castAt.clear();
		_bot.setHunting(false); // Autoplay would switch to monsters.
		if (me.getParty() == null)
		{
			AutoUseTaskManager.getInstance().startAutoUseTask(me); // Potions and self buffs keep working.
		}
		me.setTarget(enemy);
		if (dbg())
		{
			dbg("ENGAGE " + AiBot.describeObject(me, enemy) + " - " + reason + " (my HP " + me.getCurrentHpPercent() + "%, MP " + (int) me.getCurrentMp() + ")");
		}
		_bot.event("fight", reason);
		if (_fightTask == null)
		{
			_fightTask = ThreadPool.scheduleAtFixedRate(this::fightTick, 100, FIGHT_MS);
		}
	}

	/**
	 * Core 03.12 (user quiz 03.12 "white": "the fight breaks off as soon as the enemy turns white; the first hit is allowed"): a foe that
	 * was flagged / red and is white now - the fight ends at once; a foe white from the start has {@value #WHITE_GRACE_MS} ms to answer the
	 * first hit; a white foe below {@value #WHITE_LOW_HP_PCT} % is not hit again. The PREDATOR's PK and a war both ways go on (the caller).
	 * ADR-0142 (user quiz 26.12): only the white one is left alone - while another enemy still fights, the fight goes on with that one.
	 * @return {@code true} if the fight was ended or went over to another enemy
	 */
	private boolean whiteStop(Player me, Player foe)
	{
		if (!white(me, foe))
		{
			_foeAnswered = true;
			_whiteSince = 0;
			return false;
		}
		final long now = System.currentTimeMillis();
		if (_whiteSince == 0)
		{
			_whiteSince = now;
		}
		final boolean low = foe.getCurrentHpPercent() < WHITE_LOW_HP_PCT;
		final String why;
		if (_foeAnswered)
		{
			why = "his flag is gone - he is white now";
		}
		else if (low)
		{
			why = "he is white and nearly dead";
		}
		else if ((now - _whiteSince) > WHITE_GRACE_MS)
		{
			why = "he is white and did not answer for " + (WHITE_GRACE_MS / 1000) + " s";
		}
		else
		{
			return false;
		}
		_whiteLeft.values().removeIf(t -> t < now);
		_whiteLeft.put(foe.getName().toLowerCase(), now + WHITE_LEFT_MS);
		final Player next = AiTacticsFight.nextFighting(me, foe);
		if ((next != null) && goOnWith(me, foe, next, why))
		{
			return true;
		}
		final boolean feud = _feud;
		_feud = false; // No "next enemy of the other side" after this one.
		endFight("WHITE: " + why + " - a kill would give karma, the fight is over", false);
		if (feud)
		{
			AiRival.noAnswer(me, foe); // The fight over the place: the silent side gives way.
		}
		return true;
	}

	/** ADR-0142: the running fight leaves the white {@code foe} and goes on with {@code next} - no hunt in between. */
	private synchronized boolean goOnWith(Player me, Player foe, Player next, String why)
	{
		if (_enemy != foe)
		{
			return false; // Ended or turned to another one meanwhile.
		}
		_enemy = next;
		_whiteSince = 0;
		_foeAnswered = false;
		_fightStarted = System.currentTimeMillis();
		_blindSince = 0;
		me.getAI().setIntentionActive(); // The attack on the white one stops.
		me.setTarget(next);
		if (dbg())
		{
			dbg("WHITE: " + foe.getName() + " - " + why + "; goes on with " + next.getName());
		}
		return true;
	}

	private void fightTick()
	{
		final Player me = _bot.getPlayer();
		final Creature enemy = _enemy;
		try
		{
			if ((me == null) || (enemy == null))
			{
				endFight("no enemy", false);
				return;
			}
			if (me.isDead())
			{
				endFight("died", false);
				return;
			}
			if (enemy.isDead())
			{
				endFight("enemy down", true);
				return;
			}
			if (enemy.isPlayable() && (own(me, enemy.asPlayer()) || AiLimits.isDrainer(enemy.asPlayer())))
			{
				endFight("own side now (party / clan / alliance) or a drainer under the limits", false); // Core 26.11c
				return;
			}
			if (enemy.isPlayable() && !_duel && AiCursed.truce(me, enemy.asPlayer()))
			{
				endFight("both hunt the holder of the cursed weapon - a truce", false); // ADR-0111: a fight begun before the hunt, the holder who lost the weapon.
				return;
			}
			if (enemy.isPlayer() && !_duel && !_pk && whiteStop(me, enemy.asPlayer()))
			{
				return;
			}
			if (_duel)
			{
				final int mine = me.getDuelState();
				final int theirs = enemy.isPlayer() ? enemy.asPlayer().getDuelState() : 0;
				if (!me.isInDuel() || (mine != org.l2jmobius.gameserver.entity.actor.holders.player.Duel.DUELSTATE_DUELLING) || (theirs != org.l2jmobius.gameserver.entity.actor.holders.player.Duel.DUELSTATE_DUELLING))
				{
					final int result = (mine == org.l2jmobius.gameserver.entity.actor.holders.player.Duel.DUELSTATE_WINNER) || (theirs == org.l2jmobius.gameserver.entity.actor.holders.player.Duel.DUELSTATE_DEAD) ? 1 : (mine == org.l2jmobius.gameserver.entity.actor.holders.player.Duel.DUELSTATE_DEAD) ? -1 : 0;
					_bot.getPvp().duelResult(result);
					endFight("duel over (" + (result > 0 ? "won" : result < 0 ? "lost" : "interrupted") + ")", result > 0);
					return;
				}
			}
			// ADR-0055 (owner quiz 12.12: "they try to fight in a peace zone"): the bot itself inside a peace zone ends a fight with a
			// player too (it was only the enemy's zone: the bot stood in town and "hit" someone outside - the core refuses every blow).
			if ((me.calculateDistance3D(enemy) > LOSE_RANGE) || !enemy.isVisibleFor(me) || enemy.isInsideZone(ZoneId.PEACE) || peaceBars(enemy.isPlayable() && !_duel, me.isInsideZone(ZoneId.PEACE)) || ((System.currentTimeMillis() - _fightStarted) > (_feud ? FEUD_FIGHT_MS : MAX_FIGHT_MS)))
			{
				endFight("lost the enemy (distance " + (int) me.calculateDistance3D(enemy) + ", peace " + enemy.isInsideZone(ZoneId.PEACE) + ")", false);
				return;
			}
			if (AiSiege.busy(_bot) && enemy.isPlayable())
			{
				final String off = AiSiegeDefence.drop(_bot, me, enemy);
				if (off != null)
				{
					endFight(off, false); // Core 27.11c: the post (leash, the tank's destroyer, the keeper's gate).
					return;
				}
			}
			// Core 27.11d (user quiz 27.11 "no sight - do not wait"; the test 27.11 10:16: Perar stood 4 min 150 from Oleys on the stairs of the
			// throne, "behind cover"): in a siege a foe out of sight - walk to him by the core's path; 5 s and still not seen - another foe
			// (this one skipped for 20 s unless he hits the bot).
			if (AiSiege.busy(_bot) && enemy.isPlayable() && !me.isCastingNow() && !org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canSeeTarget(me, enemy))
			{
				final long now = System.currentTimeMillis();
				if (_blindSince == 0)
				{
					_blindSince = now;
				}
				if ((now - _blindSince) > BLIND_MS)
				{
					_blind.put(enemy.getName(), now + BLIND_SKIP_MS);
					_blindSince = 0;
					endFight("нет прямой видимости " + (BLIND_MS / 1000) + " с - другой враг", false);
					return;
				}
				if (!me.isMoving() || (Rnd.get(3) == 0))
				{
					me.getAI().setIntentionMoveTo(new org.l2jmobius.gameserver.entity.Location(enemy.getX(), enemy.getY(), enemy.getZ()));
				}
				return;
			}
			_blindSince = 0;
			if (me.isCastingNow() || me.isAttackingNow() && (Rnd.get(3) > 0))
			{
				return;
			}
			// Core 27.11e (user 27.11 12:11: "they run and stand fighting in heaps, right against each other"): in a siege a bot crowded by its
			// own side (another one within 30) at its target steps to a free side of the target at the same distance.
			if (AiSiege.busy(_bot) && enemy.isPlayable() && spreadOut(me, enemy))
			{
				return;
			}
			if (me.getTarget() != enemy)
			{
				me.setTarget(enemy);
			}
			// Core 26.11 (user quiz 26.11 "осады"): a gate, a wall, a tower or a flag - the hitters hit, the mages burn it with their
			// nukes, a pet (a siege golem) goes for it too; healers and buffers never waste themselves on stone.
			if (AiSiege.isStructure(enemy))
			{
				structureTick(me, enemy);
				return;
			}
			// Core 19.11c (user 19.11 quiz): Greater CP Potion in PvP when CP falls below half (free for bots in the GM shop).
			if (enemy instanceof Player)
			{
				drinkCp(me);
				// Core 27.11f (user 27.11: "two mages fighting with their fists for half an hour"; quiz round 7): a mana potion below 20 % MP
				// in a fight with a player - any class (never on a hunt: the hunt rests sitting).
				if (AiRaid.manaLow(me))
				{
					AiRaid.drinkMana(me);
				}
			}
			// ADR-0055 (owner quiz 12.12: "hits with the sword"): the holder of a cursed weapon - any class - fights with it. The core
			// refuses its skills (Player#useMagic: only Void Burst / Void Flow) and a caster "stays back while it has mana" below.
			if (AiSocial.handsLocked(me))
			{
				enemy.onForcedAttack(me);
				return;
			}
			// 1. Low HP (lost more than 35%): heal self, but not heal after heal - hit back in between (Core 06.11b, user). Core 19.11c: the
			// class's fast heal (Greater Battle Heal...) - not the most MP-hungry one (Greater Group Heal, Vitalize - Oros / Lorek 19.11).
			if (selfHealDue(me))
			{
				final Skill planned = AiTacticsPlan.heal(me, me, true);
				final Skill heal = planned != null ? planned : bestSkill(me, true, s -> s.hasEffectType(EffectType.HEAL) && selfTargetable(s) && (s.getTargetType() != TargetType.PARTY));
				if (heal != null)
				{
					_selfHealAt = System.currentTimeMillis();
					cast(me, me, heal, false);
					return;
				}
			}
			// Core 17.11c (user quiz): in a fight over a place a healer keeps its side above half HP first (the support reflex heals).
			final boolean support = AiGroup.isSupport(me);
			if (_feud && AiGroup.isHealer(me) && (allyBelow(me, ALLY_HP_PCT) != null))
			{
				return;
			}
			// 2. Core 19.11 (user 19.11 quiz): combat v2 - the class's skills by use (no newbie skills), distance and kiting, closing in,
			// backstabs, the pet first, the party's focus (healer, mage, archer...), peeling for the healer (AiTactics).
			final boolean group = _feud || AiSiege.busy(_bot) || AiRaid.busy(_bot) || (partyMatesNear(me, 1200) > 0);
			if (!(support && _feud && (allyBelow(me, MORTAL_HP_PCT) != null)))
			{
				final AiTactics.Step step = AiTacticsFight.fight(_bot, me, enemy, s -> recent(s.getId(), (s.isDebuff() && !s.isDamage()) ? 8_000 : 0) && usable(me, s.getTargetType() == TargetType.SELF ? me : enemy, s), group);
				switch (step.kind())
				{
					case CAST ->
					{
						if (dbg())
						{
							dbg("TACTICS " + step.why());
						}
						cast(me, step.target(), step.skill(), step.target() != me);
						return;
					}
					case MOVED ->
					{
						if (dbg() && !step.why().isEmpty() && (Rnd.get(4) == 0))
						{
							dbg("TACTICS " + step.why());
						}
						return;
					}
					case SWITCH ->
					{
						if ((step.target() != null) && step.target().isPlayable() && (own(me, step.target().asPlayer()) || AiLimits.isDrainer(step.target().asPlayer()) || AiCursed.truce(me, step.target().asPlayer())))
						{
							return; // Core 26.11c (user quiz 26.11 "свои"): never switches to its own side; ADR-0111: nor to another hunter.
						}
						if (dbg())
						{
							dbg("TACTICS switch: " + step.why());
						}
						_enemy = step.target();
						me.setTarget(step.target());
						return;
					}
					case GIVE_UP ->
					{
						endFight(step.why(), false);
						return;
					}
					case RETREAT ->
					{
						retreat(me, enemy, step.why());
						return;
					}
					default ->
					{
					}
				}
			}
			// 2a. Core 17.11c: mana burn (Mana Burn, Aura Sink...) on a caster with MP left.
			if (_feud && (enemy.getMaxMp() > 0) && ((enemy.getCurrentMp() * 100) > (enemy.getMaxMp() * 30)) && (Rnd.get(2) == 0))
			{
				final Skill burn = bestSkill(me, false, s -> hasEffect(s, "MagicalDamageMp") && recent(s.getId(), 0) && usable(me, enemy, s));
				if (burn != null)
				{
					cast(me, enemy, burn, true);
					return;
				}
			}
			// 2b. Core 15.11b (user 15.11: "important attack skills on the ore"): Turn Undead / Banish Undead / Banish Seraph on the race
			// they are made for while the monster is fresh - a 25% lethal strike (HP to 1) and fear; 3-10 Soul / Spirit Ore a cast.
			final Skill lethal = lethalSkill(me, enemy);
			if (lethal != null)
			{
				cast(me, enemy, lethal, true);
				return;
			}
			// 2c. Core 15.11b: Aura Flash (any damage aura) when the enemy stands in its range and nothing else there would be pulled.
			final Skill aura = auraSkill(me, enemy);
			if (aura != null)
			{
				cast(me, enemy, aura, false); // Not forced: the aura never hits a player who is not flagged.
				return;
			}
			// 3. Core 19.11: the casters do not walk into melee while they have MP (and a summoner whose pet fights stays back); a mage
			// out of MP, the fighters and the archers attack (Ctrl+click).
			final AiTactics.Role role = AiTactics.role(me);
			final boolean caster = (role == AiTactics.Role.NUKER) || (role == AiTactics.Role.HEALER) || (role == AiTactics.Role.BUFFER) || (role == AiTactics.Role.SUMMONER);
			if (caster && ((me.getCurrentMp() > (me.getMaxMp() * 0.15)) || ((role == AiTactics.Role.SUMMONER) && (me.getSummon() != null) && !me.getSummon().isDead())))
			{
				return;
			}
			if (AiTacticsOdds.asleep(enemy) && (enemy instanceof Player))
			{
				return; // Core 19.11c (user 19.11): a sleeping player is not woken by a hit.
			}
			enemy.onForcedAttack(me);
		}
		catch (Exception e)
		{
			if (dbg())
			{
				dbg("FIGHT TICK EXCEPTION " + e);
			}
		}
	}

	/** Core 26.11: one hit at a siege structure by the role (see fightTick). */
	private void structureTick(Player me, Creature enemy)
	{
		final AiTactics.Role role = AiTactics.role(me);
		if ((role == AiTactics.Role.HEALER) || (role == AiTactics.Role.BUFFER))
		{
			endFight("a healer / buffer does not break stone", false);
			return;
		}
		// Core 27.11b: a siege machine breaks it with its own skill; a melee bot far from a door walks to the gate's face first.
		if (!AiSiegeWar.machineHit(me, enemy))
		{
			AiTactics.petAttack(_bot, me, enemy);
		}
		if ((enemy instanceof org.l2jmobius.gameserver.entity.actor.instance.Door door) && AiSiegeWar.approachDoor(_bot, me, door))
		{
			return;
		}
		// Core 27.11g (user 27.11 16:50: "the mages hit the gate with casts only below 10 %, they started at once, spending the mana"): a
		// gate leaf above that - a mage leaves it (AiSiegeWar.breach sends it on the defenders), a summoner leaves it to its pet.
		final boolean gateUp = (enemy instanceof org.l2jmobius.gameserver.entity.actor.instance.Door gate) && !AiSiegeWar.finishing(gate);
		if ((role == AiTactics.Role.NUKER) && gateUp)
		{
			endFight("маг не тратит ману на ворота выше " + AiSiegeWar.FINISH_PCT + " %", false);
			return;
		}
		if ((role == AiTactics.Role.NUKER) || (role == AiTactics.Role.SUMMONER))
		{
			if (!gateUp && (me.getCurrentMp() > (me.getMaxMp() * 0.25)))
			{
				final Skill nuke = bestSkill(me, false, s -> s.isDamage() && recent(s.getId(), 0) && usable(me, enemy, s));
				if (nuke != null)
				{
					cast(me, enemy, nuke, true);
					return;
				}
			}
			if ((role == AiTactics.Role.SUMMONER) && (me.getSummon() != null) && !me.getSummon().isDead())
			{
				return; // The pet hits; the summoner keeps its MP.
			}
		}
		enemy.onForcedAttack(me);
	}

	/** Core 17.11c: a fight over a place (AiRival) - no running, the next enemy of the other side afterwards. */
	synchronized void engageFeud(Player enemy, String reason)
	{
		engage(enemy, reason);
		if (_enemy == enemy)
		{
			_feud = true;
		}
	}

	/** Phase 2b: the duel began (countdown over) - fight the opponent until the duel ends. */
	synchronized void duel(Player opponent, String reason)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (opponent == null) || (_enemy == opponent))
		{
			return;
		}
		_enemy = null; // engage() starts fresh
		engage(opponent, reason);
		_duel = _enemy == opponent;
	}

	boolean isDueling()
	{
		return _duel && (_enemy != null);
	}

	/** Party members (not itself) within the range. */
	private static int partyMatesNear(Player me, int range)
	{
		if (!me.isInParty())
		{
			return 0;
		}
		int n = 0;
		for (Player m : me.getParty().getMembers())
		{
			if ((m != me) && !m.isDead() && (me.calculateDistance3D(m) <= range))
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * Phase 2b (user): a monster on a healer / buffer / mage of the party is hit first; a knight pulls it with an aggro skill
	 * (Aggression, Tribunal, Judgment, Aura of Hate), other fighters pull it with damage. Mages and supports do not peel.
	 */
	private boolean peel(Player me)
	{
		final long now = System.currentTimeMillis();
		if (((now - _peelAt) < PEEL_GAP_MS) || !me.isInParty() || AiGroup.isSupport(me) || AiGroup.isMystic(me) || _bot.getBuffs().isDealing() || (_enemy != null))
		{
			return false;
		}
		final org.l2jmobius.gameserver.entity.actor.instance.Monster mob = peelTarget(me, PEEL_RANGE);
		if ((mob == null) || AiHunt.otherPair(me, mob)) // ADR-0108 (round 3): another pair of the party is on it already.
		{
			return false;
		}
		_peelAt = now;
		for (int id : AGGRO_SKILLS)
		{
			final Skill s = me.getKnownSkill(id);
			if ((s == null) || me.isSkillDisabled(s) || (me.getCurrentMp() < (s.getMpConsume() + s.getMpInitialConsume())) || !recent(id, 4000))
			{
				continue;
			}
			if ((s.getTargetType() == TargetType.AURA) && (me.calculateDistance3D(mob) > 200))
			{
				continue; // Aura of Hate: only when the mob is next to it.
			}
			cast(me, s.getTargetType() == TargetType.AURA ? me : mob, s, true);
			if (dbg())
			{
				dbg("PEEL " + AiBot.describeObject(me, mob) + " off " + AiBot.victimName(mob) + " with " + s.getName());
			}
			return true;
		}
		if (me.getTarget() != mob)
		{
			if (dbg())
			{
				dbg("PEEL " + AiBot.describeObject(me, mob) + " off " + AiBot.victimName(mob) + " with damage");
			}
			_bot.attack(mob);
			return true;
		}
		return false;
	}

	/** A live monster that hits a healer / buffer / mage of the party (not this bot), nearest to its victim. */
	static org.l2jmobius.gameserver.entity.actor.instance.Monster peelTarget(Player me, int range)
	{
		if ((me == null) || !me.isInParty())
		{
			return null;
		}
		org.l2jmobius.gameserver.entity.actor.instance.Monster best = null;
		double bestD = Double.MAX_VALUE;
		for (org.l2jmobius.gameserver.entity.actor.instance.Monster m : World.getVisibleObjectsInRange(me, org.l2jmobius.gameserver.entity.actor.instance.Monster.class, range))
		{
			if (m.isAlikeDead() || !(AiBot.victimOf(m) instanceof Player victim) || (victim == me) || !me.getParty().containsPlayer(victim) || !(AiGroup.isSupport(victim) || AiGroup.isMystic(victim)) || !m.isAutoAttackable(me) || AiHunt.tooStrong(me, m)) // User quiz 25.12: far above this fighter.
			{
				continue;
			}
			final double d = m.calculateDistance3D(victim);
			if (d < bestD)
			{
				best = m;
				bestD = d;
			}
		}
		return best;
	}

	/** Core 16.11: not waiting after refusals by the core, and the skill's conditions (the weapon it needs) hold for this target. */
	private boolean usable(Player me, Creature target, Skill s)
	{
		final long[] r = _refused.get(s.getId());
		if ((r != null) && (System.currentTimeMillis() < r[1]))
		{
			return false;
		}
		return s.checkCondition(me, target, false);
	}

	private boolean recent(int skillId, long gap)
	{
		final Long at = _castAt.get(skillId);
		return (at == null) || ((System.currentTimeMillis() - at) >= gap);
	}

	private static boolean selfTargetable(Skill s)
	{
		final TargetType t = s.getTargetType();
		return (t == TargetType.SELF) || (t == TargetType.ONE) || (t == TargetType.PARTY) || (t == TargetType.CLAN) || (t == TargetType.PARTY_MEMBER);
	}

	/**
	 * The most mana-hungry usable skill (proxy for the strongest) matching {@code filter}: active, not a toggle, learned,
	 * not on reuse, enough MP, single target (or self for heals).
	 */
	private static Skill bestSkill(Player me, boolean heal, java.util.function.Predicate<Skill> filter)
	{
		Skill best = null;
		for (Skill s : me.getAllSkills())
		{
			// Core 15.11b: ore is no reason for a town trip any more - a skill whose Soul / Spirit Ore ran out is skipped until the next
			// trip (the core refuses the cast; Major Heal without ore would have been tried on every tick instead of Greater Heal).
			if (!s.isActive() || s.isToggle() || me.isSkillDisabled(s) || (s.getMpConsume() > me.getCurrentMp()) || !AiBuffs.hasReagents(me, s))
			{
				continue;
			}
			final TargetType t = s.getTargetType();
			if (!heal && (t != TargetType.ONE))
			{
				continue;
			}
			if ((s.getId() == 254) || (s.getId() == 42)) // Spoil / Sweeper are not weapons.
			{
				continue;
			}
			if (filter.test(s) && ((best == null) || (s.getMpConsume() > best.getMpConsume())))
			{
				best = s;
			}
		}
		return best;
	}

	/**
	 * Core 15.11b: Banish Undead (Paladin, Soul Ore), Banish Seraph (Dark Avenger / Shillien Knight, Soul Ore), Turn Undead (Bishop /
	 * Elder, Spirit Ore) - fear and a {@code fullLethal} 25 strike on one monster of the race in the skill's condition (datapack
	 * stats/skills 00400-00499 / 01400-01499, checked 15.11).
	 */
	private static final int[] LETHAL_RACE_SKILLS =
	{
		405,
		450,
		1400
	};
	/** A lethal strike is worth its ore while the monster has at least this much HP (%). */
	private static final int LETHAL_MIN_HP_PCT = 50;

	/** Core 15.11b: a lethal race skill for this enemy (its race, fresh, ore, MP, no reuse), or null. */
	private Skill lethalSkill(Player me, Creature enemy)
	{
		// The fear makes the monster run: not by the tank of a party (it would lose the monster it holds).
		if ((enemy.getCurrentHpPercent() < LETHAL_MIN_HP_PCT) || (me.isInParty() && "TANK".equals(AiSocial.profile(me).role())))
		{
			return null;
		}
		for (int id : LETHAL_RACE_SKILLS)
		{
			final Skill s = me.getKnownSkill(id);
			// checkCondition: the target race of the skill (ConditionTargetRace) - its refusal message goes to a bot without a client.
			if ((s != null) && !me.isSkillDisabled(s) && (me.getCurrentMp() >= (s.getMpConsume() + s.getMpInitialConsume())) && AiBuffs.hasReagents(me, s) && recent(id, 0) && s.checkCondition(me, enemy, false))
			{
				return s;
			}
		}
		return null;
	}

	/**
	 * Core 15.11b (user: Spellsinger's attack skill on the ore - Aura Flash, AURA 200, 2-4 Spirit Ore, cancels the monsters' target): a
	 * damage aura while the enemy is inside its range and every other monster there already fights this bot or its party (no new
	 * aggro), no player outside the party stands in it.
	 */
	private Skill auraSkill(Player me, Creature enemy)
	{
		Skill best = null;
		for (Skill s : me.getAllSkills())
		{
			if ((s.getTargetType() != TargetType.AURA) || !s.isActive() || s.isToggle() || !s.isDamage() || me.isSkillDisabled(s) || ((s.getMpConsume() + s.getMpInitialConsume()) > me.getCurrentMp()) || !AiBuffs.hasReagents(me, s) || !recent(s.getId(), 0))
			{
				continue;
			}
			if ((s.getAffectRange() > 0) && (me.calculateDistance3D(enemy) <= (s.getAffectRange() - 20)) && ((best == null) || (s.getMpConsume() > best.getMpConsume())))
			{
				best = s;
			}
		}
		if (best == null)
		{
			return null;
		}
		for (Creature c : World.getVisibleObjectsInRange(me, Creature.class, best.getAffectRange() + 50))
		{
			if ((c == enemy) || c.isAlikeDead())
			{
				continue;
			}
			if (c instanceof Player other)
			{
				if (!me.isInParty() || !me.getParty().containsPlayer(other))
				{
					return null;
				}
				continue;
			}
			if (c.isAttackable())
			{
				final Creature victim = AiBot.victimOf(c);
				if (!((victim == me) || ((victim instanceof Player vp) && me.isInParty() && me.getParty().containsPlayer(vp))))
				{
					return null; // An idle monster (or a guard) would be pulled.
				}
			}
		}
		return best;
	}

	/** Phase 2: party buffs at most every {@value #PARTY_BUFF_GAP_MS} ms. */
	static final long PARTY_BUFF_GAP_MS = 2500;
	static final long SIEGE_BUFF_GAP_MS = 1500;
	private long _partyBuffAt;

	/**
	 * Phase 2 (AiBuffs): a buffer in a party keeps the members buffed from the spot - fighter buffs on fighters, mage buffs on
	 * mages, chants on itself (they cover the party); MP is kept for heals. Other members buff only when they promised it
	 * (AiGroup bargain). Not in a fight of its own, not while escaping.
	 */
	/** Core 27.11j (user quiz 27.11, round 10: "a full buff at the start of the test"): the party rebuff now, no buff blocked. */
	void freshBuffs()
	{
		_partyBuffAt = 0;
		_partyBuffBlocked.clear();
		_lastPartyBuff = null;
	}

	private boolean partyBuff(Player me)
	{
		final long now = System.currentTimeMillis();
		final boolean siege = AiSiege.busy(_bot);
		// Core 27.11j (user quiz 27.11, round 10): in a siege a buff every 1.5 s (between the heals and the hits).
		if (((now - _partyBuffAt) < (siege ? SIEGE_BUFF_GAP_MS : PARTY_BUFF_GAP_MS)) || (!me.isInParty() && !siege) || !(_bot.getGroup().buffsParty() || (siege && (AiGroup.isBuffer(me) || AiBuffs.isDancer(me)))) || _bot.getBuffs().isDealing())
		{
			return false;
		}
		_partyBuffAt = now;
		// Core 15.11 (15.11 night: Orar cast Clarity on himself 3 025 times, Seran War Chant 2 814 - every cast dropped by the core):
		// a party buff that did not land within 8 s is not tried again for 3 minutes.
		final AiBuffs.Cast last = _lastPartyBuff;
		if ((last != null) && ((now - _lastPartyBuffAt) > 8000))
		{
			_lastPartyBuff = null;
			if ((last.target() instanceof Player lp) && !lp.isDead() && !AiBuffs.covered(lp, last.skill()))
			{
				_partyBuffBlocked.put(last.skill().getId(), now + 180_000);
				if (dbg())
				{
					dbg("party buff " + last.skill().getName() + " on " + lp.getName() + " did not land - not tried for 3 min");
				}
			}
			else if ((last.target() instanceof org.l2jmobius.gameserver.entity.actor.Summon sp) && !sp.isDead() && !AiBuffs.petCovered(sp, last.skill(), false))
			{
				_partyBuffBlocked.put(last.skill().getId(), now + 180_000); // Core 15.11e: a pet buff that did not land.
				if (dbg())
				{
					dbg("party buff " + last.skill().getName() + " on the pet " + sp.getName() + " did not land - not tried for 3 min");
				}
			}
		}
		_partyBuffBlocked.values().removeIf(until -> until < now);
		final boolean hasHeal = bestSkill(me, true, s -> s.hasEffectType(EffectType.HEAL)) != null;
		final AiBuffs.Cast c = AiBuffs.nextPartyBuff(me, hasHeal, _partyBuffBlocked.keySet(), siege ? siegeAllies(me) : List.of());
		if (c == null)
		{
			return false;
		}
		cast(me, c.target(), c.skill(), false); // The cast debug line names the buff and the member.
		// A chant / song lands on the caster too - a member next to it shows whether it worked.
		_lastPartyBuff = AiBuffs.castOnSelf(c.skill()) ? new AiBuffs.Cast(c.skill(), firstOtherMember(me)) : c;
		_lastPartyBuffAt = now;
		return true;
	}

	private long _spreadAt;

	/** Core 27.11e: a step to a free side of the target when one of my side stands within 30 of me. @return stepping */
	private boolean spreadOut(Player me, Creature enemy)
	{
		final long now = System.currentTimeMillis();
		if (((now - _spreadAt) < 2500) || me.isMoving() || me.isMovementDisabled())
		{
			return false;
		}
		final List<Player> mine = new java.util.ArrayList<>();
		boolean crowded = false;
		for (Player o : org.l2jmobius.gameserver.entity.World.getVisibleObjectsInRange(me, Player.class, 400))
		{
			if ((o != me) && !o.isDead() && AiSiegeWar.sameSide(me, o))
			{
				mine.add(o);
				crowded |= me.calculateDistance2D(o) < 30;
			}
		}
		if (!crowded)
		{
			return false;
		}
		_spreadAt = now;
		final double d = Math.max(45, me.calculateDistance2D(enemy));
		final boolean melee = d < 160;
		final double base = Math.atan2(me.getY() - enemy.getY(), me.getX() - enemy.getX());
		final double step = Math.toRadians(melee ? 35 : 15);
		final org.l2jmobius.gameserver.geoengine.GeoEngine geo = org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance();
		for (int k = 1; k <= 8; k++)
		{
			final double a = base + (step * ((k + 1) / 2) * ((k % 2) == 1 ? 1 : -1));
			final int x = enemy.getX() + (int) (Math.cos(a) * d);
			final int y = enemy.getY() + (int) (Math.sin(a) * d);
			boolean free = true;
			for (Player o : mine)
			{
				if (Math.hypot(o.getX() - x, o.getY() - y) < 40)
				{
					free = false;
					break;
				}
			}
			if (!free)
			{
				continue;
			}
			final int z = geo.hasGeo(x, y) ? geo.getHeight(x, y, me.getZ()) : me.getZ();
			if ((Math.abs(z - me.getZ()) > 60) || !geo.canMoveToTarget(me.getX(), me.getY(), me.getZ(), x, y, z, me.getInstanceId()))
			{
				continue;
			}
			me.getAI().setIntentionMoveTo(new org.l2jmobius.gameserver.entity.Location(x, y, z));
			if (dbg() && (Rnd.get(4) == 0))
			{
				dbg("TACTICS не в куче: шаг на свободную сторону " + enemy.getName() + " (" + (melee ? "ближний" : "дальний") + ", " + (int) d + ")");
			}
			return true;
		}
		return false;
	}

	/** Core 27.11e: the players of my siege side within 700, alive, the risen first (they have no buffs). */
	private static List<Player> siegeAllies(Player me)
	{
		final List<Player> out = new java.util.ArrayList<>();
		for (Player o : org.l2jmobius.gameserver.entity.World.getVisibleObjectsInRange(me, Player.class, 700))
		{
			if ((o != me) && !o.isDead() && AiSiegeWar.sameSide(me, o))
			{
				out.add(o);
			}
		}
		out.sort(java.util.Comparator.comparingInt(Player::getBuffCount));
		return out;
	}

	/** Core 15.11: party buffs that did not land - skill id -> not before. */
	private final java.util.Map<Integer, Long> _partyBuffBlocked = new java.util.concurrent.ConcurrentHashMap<>();
	private AiBuffs.Cast _lastPartyBuff;
	private long _lastPartyBuffAt;

	/** A party member other than me (to see whether a party buff landed), or me. */
	private static Creature firstOtherMember(Player me)
	{
		if (me.isInParty())
		{
			for (Player m : me.getParty().getMembers())
			{
				if ((m != me) && !m.isDead() && (me.calculateDistance3D(m) <= 900))
				{
					return m;
				}
			}
		}
		return me;
	}

	/**
	 * Phase 2 (AiBuffs deals): one buff on the buyer / a party member. Refused while casting, when the skill is on reuse or the MP
	 * is short - the deal then tries again or skips the buff.
	 * @return the cast was started
	 */
	boolean castBuff(Player me, Creature target, Skill skill)
	{
		if ((me == null) || (target == null) || (skill == null) || me.isDead() || me.isCastingNow() || me.isSkillDisabled(skill) || (me.getCurrentMp() < (skill.getMpConsume() + skill.getMpInitialConsume())))
		{
			return false;
		}
		cast(me, target, skill, false);
		return true;
	}

	/**
	 * Core 07.12b (user quiz 07.12): Recharge ({@value AiMana#RECHARGE}) on the mystic AiMana.rechargeTarget picks among {@code pool} -
	 * on a hunt (AiCombat.support) and at a raid boss ({@code raid}: AiRaid.heal, the healer first, the core walks into the cast range).
	 * Not while sitting; the cast is {@link #castBuff} (reuse, MP and casting checked there).
	 * @return the cast was started
	 */
	boolean recharge(Player me, java.util.Collection<Player> pool, boolean raid)
	{
		if ((me == null) || me.isDead() || me.isSitting() || me.isCastingNow())
		{
			return false;
		}
		final Skill skill = me.getKnownSkill(AiMana.RECHARGE);
		if ((skill == null) || me.isSkillDisabled(skill))
		{
			return false;
		}
		final List<Player> who = new java.util.ArrayList<>();
		final List<AiMana.Mate> mates = new java.util.ArrayList<>();
		for (Player p : pool)
		{
			if (p != null)
			{
				who.add(p);
				mates.add(AiMana.mate(me, p));
			}
		}
		final int i = AiMana.rechargeTarget(AiMana.share(me.getCurrentMp(), me.getMaxMp()), raid, mates);
		if ((i < 0) || !castBuff(me, who.get(i), skill))
		{
			return false;
		}
		if (dbg())
		{
			dbg("RECHARGE " + who.get(i).getName() + " (MP " + (int) who.get(i).getCurrentMp() + "/" + who.get(i).getMaxMp() + (raid ? ", raid" : "") + ")");
		}
		return true;
	}

	private void cast(Player me, Creature target, Skill skill, boolean force)
	{
		// Core 27.11d (the test 27.11: 2021 casts "REFUSED by the core" in 14 min of a siege, each turning the skill off for 60-120 s - most
		// were a target out of sight): out of sight - no cast and no refusal counted; a step to the target (the core's path) within 1500.
		if ((target != me) && !org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canSeeTarget(me, target))
		{
			if ((me.calculateDistance2D(target) < 1500) && !me.isMoving() && !me.isMovementDisabled())
			{
				me.getAI().setIntentionMoveTo(new org.l2jmobius.gameserver.entity.Location(target.getX(), target.getY(), target.getZ()));
			}
			if (dbg() && (Rnd.get(4) == 0))
			{
				dbg("cast " + skill.getName() + " on " + target.getName() + " - out of sight, walks to see it");
			}
			return;
		}
		final WorldObject saved = me.getTarget();
		me.setTarget(target);
		final boolean ok = me.useMagic(skill, force, false);
		final long now = System.currentTimeMillis();
		_castAt.put(skill.getId(), now);
		if (ok && (target != me))
		{
			AiTacticsOdds.noteTry(_bot, target, skill); // Core 19.11c: the tries of a control / debuff this fight.
		}
		long wait = 0;
		if (ok)
		{
			_refused.remove(skill.getId());
		}
		else
		{
			final long[] r = _refused.computeIfAbsent(skill.getId(), k -> new long[2]);
			r[0]++;
			wait = Math.min(REFUSED_MAX_MS, REFUSED_FIRST_MS << Math.min(10, r[0] - 1));
			r[1] = now + wait;
		}
		if (dbg())
		{
			dbg("cast " + skill.getName() + " on " + target.getName() + (ok ? "" : " - REFUSED by the core, not cast again for " + (wait / 1000) + " s") + " (HP " + me.getCurrentHpPercent() + "%, target HP " + target.getCurrentHpPercent() + "%)");
		}
		if ((target == me) && (saved != null) && (saved != me))
		{
			ThreadPool.schedule(() -> me.setTarget(saved), 1500);
		}
	}

	/** Core 27.11h: the siege drops this fight (a melee without a spot at a gate's hinge - AiSiegeWar.approachDoor). */
	void dropFight(String why)
	{
		endFight(why, false);
	}

	private void endFight(String why, boolean won)
	{
		endFight(why, won, true);
	}

	/** @param resume re-apply the mode afterwards (not when the hunt's escape takes over) */
	private synchronized void endFight(String why, boolean won, boolean resume)
	{
		AiTacticsFight.fightOver(_bot, _bot.getPlayer()); // Core 19.11: toggles (Transfer Pain) off, the chase forgotten.
		final ScheduledFuture<?> task = _fightTask;
		_fightTask = null;
		if (task != null)
		{
			task.cancel(false);
		}
		final Creature enemy = _enemy;
		_enemy = null;
		if (enemy == null)
		{
			return;
		}
		final Player me = _bot.getPlayer();
		if (dbg())
		{
			dbg("FIGHT END vs " + enemy.getName() + ": " + why + " after " + ((System.currentTimeMillis() - _fightStarted) / 1000) + " s" + (me == null ? "" : ", my HP " + me.getCurrentHpPercent() + "%"));
		}
		if ((me != null) && !me.isDead())
		{
			me.setTarget(null);
			me.getAI().setIntentionActive();
			if (!won)
			{
				_bot.event("fight", "схватка с " + enemy.getName() + " закончилась: " + (why.startsWith("lost") ? "враг ушёл" : why));
			}
			final Player next = _feud && enemy.isDead() ? AiRival.nextEnemy(me) : null;
			if (next != null)
			{
				// Core 17.11c (user quiz): to the last one - the next enemy of the other side.
				_feud = false;
				ThreadPool.schedule(() -> _bot.getRival().fightWhenFree(next, "бьётся дальше за место охоты - следующий: " + next.getName()), 300);
				return;
			}
			_feud = false;
			if (resume)
			{
				ThreadPool.schedule(() -> _bot.getGoals().setMode(_bot.getGoals().getMode(), _bot.getGoals().getModePlayer()), 1500);
			}
		}
	}

	/**
	 * Core 19.11c (user 19.11 "оценка + характер"): losing clearly. In a siege / raid / event it does not leave - back behind its own
	 * (a healer of its side first, else the nearest fighter); elsewhere the fight ends, the clan is called, it runs to its own or away and
	 * reads a SoE once no melee enemy is in its face.
	 */
	private void retreat(Player me, Creature enemy, String why)
	{
		final long now = System.currentTimeMillis();
		if ((now - _retreatAt) < 1500)
		{
			return;
		}
		_retreatAt = now;
		if (dbg())
		{
			dbg("RETREAT " + why);
		}
		Player shelter = null;
		for (Player p : AiTacticsSupport.side(me, 1800))
		{
			if ((shelter == null) || (AiGroup.isHealer(p) && !AiGroup.isHealer(shelter)) || ((AiGroup.isHealer(p) == AiGroup.isHealer(shelter)) && (me.calculateDistance2D(p) < me.calculateDistance2D(shelter))))
			{
				shelter = p;
			}
		}
		final boolean stay = AiSiege.busy(_bot) || AiRaid.busy(_bot) || me.isOnEvent();
		if (stay)
		{
			if (shelter != null)
			{
				final org.l2jmobius.gameserver.entity.Location loc = AiTacticsSupport.behind(me, shelter, enemy);
				if (loc != null)
				{
					AiTactics.moveTo(me, loc);
				}
			}
			return;
		}
		endFight(why, false);
		if ((enemy instanceof Player ep) && (me.getClanId() > 0))
		{
			AiClanRecruit.callClan(_bot, ep, "отступаю, враг сильнее");
		}
		if (shelter != null)
		{
			final org.l2jmobius.gameserver.entity.Location loc = AiTacticsSupport.behind(me, shelter, enemy);
			if (loc != null)
			{
				_bot.go(loc.getX(), loc.getY(), loc.getZ(), 120, "retreat to " + shelter.getName());
				return;
			}
		}
		if (!(enemy instanceof Player ep2))
		{
			return;
		}
		if ((!AiTactics.melee(enemy) || AiTactics.held(enemy) || (me.calculateDistance2D(enemy) > 450)) && _bot.useEscapeScroll("отступает от " + enemy.getName()))
		{
			return;
		}
		flee(me, ep2);
	}

	/** Core 19.11c: a CP potion in PvP when CP is below half (instant; the fight tick goes on). */
	private void drinkCp(Player me)
	{
		final long now = System.currentTimeMillis();
		if ((me.getMaxCp() <= 0) || ((me.getCurrentCp() * 2) > me.getMaxCp()) || ((now - _cpPotionAt) < 1000) || !AiAct.canUseItems(me))
		{
			return; // Owner report 11.12: no potion while stunned / asleep / paralyzed - like a player (AiAct.canUseItems).
		}
		for (int id : new int[]
		{
			AiBrain.CP_POTION,
			AiBrain.CP_POTION_SMALL
		})
		{
			final Item potion = me.getInventory().getItemByItemId(id);
			if ((potion == null) || (potion.getCount() <= 0))
			{
				continue;
			}
			final IItemHandler h = ItemHandler.getInstance().getHandler(potion.getEtcItem());
			if (h == null)
			{
				continue;
			}
			_cpPotionAt = now;
			if (h.onItemUse(me, potion, false) && dbg())
			{
				dbg("CP potion " + potion.getName() + " (CP " + (int) me.getCurrentCp() + "/" + me.getMaxCp() + ")");
			}
			return;
		}
	}

	/** Runs away from {@code enemy} (towards the nearest town) for a while; the hunt resumes afterwards. */
	private void flee(Player me, Player enemy)
	{
		_fleeUntil = System.currentTimeMillis() + 20_000;
		_bot.setHunting(false);
		final double dx = me.getX() - enemy.getX();
		final double dy = me.getY() - enemy.getY();
		final double len = Math.max(1, Math.hypot(dx, dy));
		int x = (int) (me.getX() + ((dx / len) * 1800));
		int y = (int) (me.getY() + ((dy / len) * 1800));
		if (!AiMove.edgeSafe(me.getX(), me.getY(), x, y))
		{
			x = me.getX() - (x - me.getX()); // ADR-0117: the edge of the world that way - the other way.
			y = me.getY() - (y - me.getY());
		}
		if (dbg())
		{
			dbg("FLEE from " + enemy.getName() + " to " + x + "," + y);
		}
		_bot.event("flee", "убегал от " + enemy.getName());
		_bot.go(x, y, me.getZ(), 150, "flee from " + enemy.getName());
		ThreadPool.schedule(() -> _bot.getGoals().setMode(_bot.getGoals().getMode(), _bot.getGoals().getModePlayer()), 20_000);
	}

	boolean isFleeing()
	{
		return System.currentTimeMillis() < _fleeUntil;
	}

	// ---------------------------------------------------------------- results (AiBotManager death listener)

	/** Core 20.11: the clan name of a player for the brawl events of the chronicle, "" without a clan. */
	private static String clanName(Player p)
	{
		return (p == null) || (p.getClan() == null) ? "" : p.getClan().getName();
	}

	/** This bot killed a player. */
	void onKilledPlayer(Player victim)
	{
		final Player me = _bot.getPlayer();
		final boolean innocent = (victim.getKarma() == 0) && (victim.getPvpFlag() == 0) && !_bot.getPersona().attackedRecentlyBy(victim.getName(), 120_000);
		final String where = me == null ? "" : _bot.placeName();
		_bot.getPersona().onKilled(victim.getName(), innocent, where);
		_bot.event("pvp", (innocent ? "убил невинного " : "сразил ") + victim.getName());
		final String story = _bot.getName() + (innocent ? _bot.getPersona().g(" пролил невинную кровь: убил ", " пролила невинную кровь: убила ") : _bot.getPersona().g(" сразил в схватке ", " сразила в схватке ")) + victim.getName() + (where.isEmpty() ? "" : " у " + where) + (innocent ? " — его имя стало красным" : "");
		if (innocent)
		{
			AiChronicle.note(_bot.getName(), story, 3); // a PK is its own event
		}
		else if (!AiBotManager.getInstance().isBot(victim))
		{
			AiChronicle.noteDeath(victim.getName(), clanName(victim), _bot.getName(), clanName(me), where, story, 2); // a bot victim reports itself
		}
		_bot.getPersona().addChapter((innocent ? _bot.getPersona().g("Обагрил", "Обагрила") + " руки невинной кровью " : _bot.getPersona().g("Одолел", "Одолела") + " в схватке ") + victim.getName() + (where.isEmpty() ? "." : " у " + where + "."));
		if (innocent)
		{
			_bot.getCareer().markDue(); // Core 20.11: a PK (red name) changes the life; a kill in a brawl does not re-plan the career.
		}
		// Friends of the victim nearby remember it.
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player op = other.getPlayer();
			if ((other != _bot) && (op != null) && (me != null) && (op.calculateDistance3D(me) < HELP_RANGE) && (other.getPersona().affinity(victim.getName()) >= FRIEND_AFFINITY))
			{
				other.getPersona().adjust(_bot.getName(), -30, -30, "убил моего друга " + victim.getName());
			}
		}
	}

	/** This bot was killed by a player. */
	void onKilledByPlayer(Player killer)
	{
		final Player me = _bot.getPlayer();
		final String where = me == null ? "" : _bot.placeName();
		_bot.getPersona().onKilledBy(killer.getName(), where);
		AiChronicle.noteDeath(_bot.getName(), clanName(me), killer.getName(), clanName(killer), where, _bot.getName() + _bot.getPersona().g(" пал", " пала") + " от руки " + killer.getName() + (where.isEmpty() ? "" : " у " + where) + (killer.getKarma() > 0 ? ", убийцы с красным именем" : ""), 3);
		_bot.getPersona().addChapter(_bot.getPersona().g("Пал", "Пала") + " от руки " + killer.getName() + (where.isEmpty() ? "" : " у " + where) + _bot.getPersona().g(" и поднялся снова, затаив обиду.", " и поднялась снова, затаив обиду."));
		_bot.getCareer().markDue();
		endFight("died", false);
	}

	// ---------------------------------------------------------------- support reflex

	private void support()
	{
		final Player me = _bot.getPlayer();
		try
		{
			if ((me == null) || me.isDead() || me.isTeleporting() || AiSocial.isSelling(me) || _bot.isEscaping())
			{
				return;
			}
			if (lastHeal(me))
			{
				return; // Owner 28.12: a mage saves a dying member of a party with no healer (or with a dry one) - its own cast stops for it.
			}
			if (me.isCastingNow())
			{
				return;
			}
			if (_bot.getHunt().isFleeing())
			{
				return; // Core 04.12 (04.12 run: Joreth16 cast heals on itself for 37 s of "running" and died on the spot): it runs first.
			}
			if (AiSiege.busy(_bot) && AiSiegeWar.sealRun(_bot, me))
			{
				return; // Core 27.11i: the leader on his run to the seal - no heals of others, resurrections or buffs on the way.
			}
			if (healAlly(me))
			{
				return;
			}
			if (AiRevive.resTick(_bot, me, (_enemy != null) || isFleeing()))
			{
				return; // Core 19.11: a dead party / clan member waiting near - Resurrection or a scroll.
			}
			// Core 15.11e (user): the summoner's pet - heal / MP even in a fight, summon / cubics / its buffs out of one (AiPet).
			if (_bot.getPet().tick(me, (_enemy != null) || isFleeing()))
			{
				return;
			}
			// Core 27.11e (user 27.11 12:11: "the buffs after a death - renewed quickly"): a buffer in a siege rebuffs between its hits.
			// Core 27.11j (user quiz 27.11, round 10): the Swordsingers and Bladedancers too - their songs and dances on the party in the fight.
			if ((_enemy != null) && !isFleeing() && AiSiege.busy(_bot) && (AiGroup.isBuffer(me) || AiBuffs.isDancer(me)) && partyBuff(me))
			{
				return;
			}
			if ((_enemy != null) || isFleeing())
			{
				return;
			}
			if (protectFriend(me))
			{
				return;
			}
			if (peel(me))
			{
				return;
			}
			// Core 07.12b (user quiz 07.12): an Elder / Oracle fills a party mystic's MP (Recharge, AiMana.rechargeTarget) before the buffs.
			if (me.isInParty() && recharge(me, me.getParty().getMembers(), false))
			{
				return;
			}
			if (partyBuff(me))
			{
				return;
			}
			huntRedOrPk(me);
		}
		catch (Exception e)
		{
			if (dbg())
			{
				dbg("SUPPORT EXCEPTION " + e);
			}
		}
	}

	/**
	 * Core 06.11b (user): self heal only when HP fell below {@value #SELF_HEAL_HP}% (lost more than 35%), at most every
	 * {@value #SELF_HEAL_GAP_MS} ms - the bot hits back between heals; below {@value #SELF_HEAL_URGENT}% no gap.
	 */
	private boolean selfHealDue(Player me)
	{
		final double hp = me.getCurrentHpPercent();
		if ((hp >= SELF_HEAL_HP) || me.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		return (hp < SELF_HEAL_URGENT) || ((System.currentTimeMillis() - _selfHealAt) >= SELF_HEAL_GAP_MS);
	}

	/**
	 * Owner 28.12 (AiLastHeal): on a hunt a bot that is no healer but has a heal and the mana for it saves a party member (or itself)
	 * that is about to die, when the party has no healer near with mana. The reflex below waits for the end of a cast, and a mage on a
	 * hunt casts all the time: its own cast is stopped for the heal (a heal already being cast goes on). Not in a fight with players.
	 */
	private boolean lastHeal(Player me)
	{
		final long now = System.currentTimeMillis();
		if ((_enemy != null) || isFleeing() || AiGroup.isHealer(me) || AiSiege.busy(_bot) || (now < _lastHealMute))
		{
			return false;
		}
		List<Player> members = me.isInParty() ? me.getParty().getMembers() : List.of(me);
		if ((me.getClanId() > 0) && (now >= _lastHealLook))
		{
			// The review of 28.12 (owner: "the party and the clan in the line of sight"): the dying clan mates near, once a second.
			_lastHealLook = now + 1_000;
			final List<Player> clan = World.getVisibleObjectsInRange(me, Player.class, AiLastHeal.HEALER_RANGE, c -> (c.getClanId() == me.getClanId()) && AiLastHeal.low((int) c.getCurrentHpPercent(), c.isDead()) && (!me.isInParty() || (c.getParty() != me.getParty())));
			if (!clan.isEmpty())
			{
				members = new ArrayList<>(members);
				members.addAll(clan);
			}
		}
		boolean low = false;
		for (Player m : members)
		{
			if (AiLastHeal.low((int) m.getCurrentHpPercent(), m.isDead()))
			{
				low = true;
				break;
			}
		}
		if (!low)
		{
			return false; // The usual tick: nobody is dying, nothing more is looked at.
		}
		final Skill any = bestSkill(me, true, s -> s.hasEffectType(EffectType.HEAL) && ((s.getTargetType() == TargetType.ONE) || (s.getTargetType() == TargetType.PARTY_MEMBER)));
		final List<AiLastHeal.Mate> party = new ArrayList<>(members.size());
		for (Player m : members)
		{
			final int dist = m == me ? 0 : org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canSeeTarget(me, m) ? (int) me.calculateDistance3D(m) : AiLastHeal.UNSEEN; // Behind a wall: no heal goes there.
			party.add(new AiLastHeal.Mate((int) m.getCurrentHpPercent(), m.isDead(), (m != me) && AiGroup.isHealer(m), (int) ((m.getCurrentMp() * 100) / Math.max(1, m.getMaxMp())), dist));
		}
		final int pick = AiLastHeal.pick(false, any != null, false, party, any == null ? 0 : Math.max(600, any.getCastRange() + 200));
		if (pick < 0)
		{
			return false;
		}
		final Player target = members.get(pick);
		final Skill planned = AiTacticsPlan.heal(me, target, true);
		final Skill heal = planned != null ? planned : any;
		if ((target == me) && !selfTargetable(heal))
		{
			return false;
		}
		final Skill running = me.isCastingNow() ? me.getLastSkillCast() : null;
		final boolean healRuns = (running != null) && running.hasEffectType(EffectType.HEAL);
		final int hp = (int) target.getCurrentHpPercent();
		_lastHealFails = AiLastHeal.fails(_lastHealFails, healRuns, (target.getObjectId() != _lastHealId) || (hp > _lastHealHp), now - _lastHealTry);
		if (healRuns)
		{
			return true; // A heal is on its way.
		}
		if (AiLastHeal.backsOff(_lastHealFails))
		{
			// The review of 28.12: the game refuses the cast - the mage does not stop its own attack for it again and again.
			_lastHealFails = 0;
			_lastHealMute = now + AiLastHeal.BACK_OFF_MS;
			if (dbg())
			{
				dbg("LAST HEAL gives up for " + (AiLastHeal.BACK_OFF_MS / 1000) + " s: " + AiLastHeal.TRIES + " tries for " + target.getName() + " started no heal");
			}
			return false;
		}
		_lastHealFails++;
		_lastHealTry = now;
		_lastHealId = target.getObjectId();
		_lastHealHp = hp;
		if (me.isCastingNow())
		{
			me.abortCast();
		}
		if (dbg())
		{
			dbg("LAST HEAL " + target.getName() + " (HP " + hp + "%) with " + heal.getName() + " - no healer with mana in the party");
		}
		cast(me, target, heal, false);
		return true;
	}

	private long _lastHealMute;
	private long _lastHealLook;
	private long _lastHealTry;
	private int _lastHealFails;
	private int _lastHealId;
	private int _lastHealHp;

	/** Heals a party member / friend below 55% HP, or self below {@value #SELF_HEAL_HP}% (hunting too). */
	private boolean healAlly(Player me)
	{
		Skill heal = bestSkill(me, true, s -> s.hasEffectType(EffectType.HEAL) && ((s.getTargetType() == TargetType.ONE) || (s.getTargetType() == TargetType.PARTY_MEMBER)));
		Player worst = null;
		if (heal != null)
		{
			// Core 19.11c (user 19.11): the one pressed by two and more (the Overlord in the crowd), the defender, the leader on the seal
			// below 85 %; else the lowest below 55 %. The class's fast heal when it fits (Greater Battle Heal...).
			worst = AiTacticsSupport.priorityAlly(me, allies(me, Math.max(600, heal.getCastRange() + 200)));
			if (worst != null)
			{
				final Skill planned = AiTacticsPlan.heal(me, worst, worst.getCurrentHpPercent() < 50);
				if (planned != null)
				{
					heal = planned;
				}
			}
		}
		if ((worst == null) && (_enemy == null) && selfHealDue(me))
		{
			// Self: Self Heal (SELF), Heal / Battle Heal (ONE) - the class's fast one first (Core 19.11c), no party heal for one.
			final Skill planned = AiTacticsPlan.heal(me, me, false);
			final Skill self = planned != null ? planned : bestSkill(me, true, s -> s.hasEffectType(EffectType.HEAL) && selfTargetable(s) && (s.getTargetType() != TargetType.PARTY));
			if (self != null)
			{
				_selfHealAt = System.currentTimeMillis();
				if (dbg())
				{
					dbg("HEAL self (HP " + (int) me.getCurrentHpPercent() + "%) with " + self.getName());
				}
				cast(me, me, self, false);
				return true;
			}
			return false;
		}
		if (worst == null)
		{
			return cpHeal(me);
		}
		if (dbg())
		{
			dbg("HEAL " + worst.getName() + " (HP " + worst.getCurrentHpPercent() + "%) with " + heal.getName());
		}
		cast(me, worst, heal, false);
		return true;
	}

	/**
	 * Core 17.11c (user quiz): a Warcryer / Overlord keeps the CP of its side above {@value #ALLY_CP_PCT}% - The Honor of Pa'agrio /
	 * Pa'agrio's Fist (the party), Ritual of Life (one).
	 */
	private boolean cpHeal(Player me)
	{
		final Skill cp = bestSkill(me, true, s -> hasEffect(s, "CpHeal") && (s.getTargetType() != TargetType.SELF));
		if (cp == null)
		{
			return false;
		}
		Player low = null;
		final List<Player> side = allies(me, Math.max(600, cp.getCastRange() + 200));
		side.add(me);
		for (Player p : side)
		{
			if (!p.isDead() && (p.getMaxCp() > 0) && ((p.getCurrentCp() * 100) < (p.getMaxCp() * ALLY_CP_PCT)) && ((low == null) || ((p.getCurrentCp() / p.getMaxCp()) < (low.getCurrentCp() / low.getMaxCp()))))
			{
				low = p;
			}
		}
		if (low == null)
		{
			return false;
		}
		if (dbg())
		{
			dbg("CP " + low.getName() + " (CP " + (int) low.getCurrentCp() + "/" + low.getMaxCp() + ") with " + cp.getName());
		}
		cast(me, cp.getTargetType() == TargetType.ONE ? low : me, cp, false);
		return true;
	}

	/** Core 17.11c: the ally (party, friend) of the lowest HP below {@code pct}%, or {@code null}. */
	private Player allyBelow(Player me, int pct)
	{
		Player worst = null;
		for (Player p : allies(me, 1200))
		{
			if (!p.isDead() && !AiLimits.holdHeal(p) && (p.getCurrentHpPercent() < pct) && ((worst == null) || (p.getCurrentHpPercent() < worst.getCurrentHpPercent())))
			{
				worst = p;
			}
		}
		return worst;
	}

	/** Core 17.11c: the skill has an effect handler of this name (CpHeal, MagicalDamageMp...). */
	private static boolean hasEffect(Skill s, String name)
	{
		final List<org.l2jmobius.gameserver.mechanics.effects.AbstractEffect> effects = s.getEffects(org.l2jmobius.gameserver.mechanics.skill.EffectScope.GENERAL);
		if (effects != null)
		{
			for (org.l2jmobius.gameserver.mechanics.effects.AbstractEffect e : effects)
			{
				if (name.equals(e.getClass().getSimpleName()))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Party members and friends around (not self). */
	private List<Player> allies(Player me, int range)
	{
		final List<Player> list = new ArrayList<>();
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if ((p != me) && isFriendOf(me, p))
			{
				list.add(p);
			}
		}
		return list;
	}

	/** A player is hitting a friend nearby: help (character permitting). */
	private boolean protectFriend(Player me)
	{
		final boolean siegeDuty = AiSiege.busy(_bot);
		if (siegeDuty && AiSiegeWar.sealRun(_bot, me))
		{
			return false; // Core 27.11i (user quiz 27.11, round 9): the attacking leader on the way to the seal helps nobody.
		}
		for (Player friend : allies(me, SEE_RANGE))
		{
			for (Player other : World.getVisibleObjectsInRange(friend, Player.class, 900))
			{
				if ((other != me) && (other.getTarget() == friend) && (other.isAttackingNow() || other.isCastingNow()) && !isFriendOf(me, other) && !own(me, other) && !AiLimits.isDrainer(other) && !friend.isInDuel() && !other.isInDuel() && !friend.isInsideZone(ZoneId.PEACE))
				{
					// Core 27.11i (the test of 27.11 18:33: 314 "ENGAGE REFUSED - одна сторона осады"; Fenan buffing Orion read as an attack):
					// on a siege duty only the siege's enemy is a friend's attacker - a buff of the same side is no attack.
					if (siegeDuty && (AiSiege.fightBlock(_bot, me, other) != null))
					{
						continue;
					}
					helpFriend(friend, other);
					return _enemy != null;
				}
			}
		}
		return false;
	}

	/** Core 03.12: nobody of the red name's party / clan stands within {@value #RED_ALONE_RANGE} of him. */
	private static boolean redAlone(Player red)
	{
		for (Player p : World.getVisibleObjectsInRange(red, Player.class, RED_ALONE_RANGE))
		{
			if ((p != red) && !p.isDead() && helpSide(red, p))
			{
				return false;
			}
		}
		return true;
	}

	/** Red names nearby are fair game (DEFENSIVE / PREDATOR); the PREDATOR stance sometimes attacks an innocent (PK). */
	private void huntRedOrPk(Player me)
	{
		final String stance = _bot.getCareer().stance();
		// Core 27.11i (the test of 27.11 18:33: 294 "охотится на убийцу" in the siege - at its own side's red names): on a siege duty the
		// siege decides whom to hit.
		if (AiSiege.busy(_bot) || "PEACEFUL".equals(stance) || me.isInsideZone(ZoneId.PEACE) || me.isInParty() && me.getParty().getMembers().stream().anyMatch(m -> (m.getTarget() instanceof Creature c) && c.isRaid()) || (me.getCurrentHpPercent() < 70) || (me.getKarma() > 0))
		{
			return;
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		// Core 03.12 (user quiz 03.12 "red names": rarely and with a reckoning; the run 01.12-02.12: 2 173 deaths of "охотится на убийцу"):
		// DEFENSIVE / PREDATOR only (PEACEFUL left above), a red name alone (nobody of his party / clan near him) and not stronger than the
		// bot, at most one such hunt in RED_HUNT_GAP_MS.
		final long nowRed = System.currentTimeMillis();
		if (nowRed >= _nextRedHunt)
		{
			for (Player other : World.getVisibleObjectsInRange(me, Player.class, SEE_RANGE))
			{
				if ((other.getKarma() > 0) && !other.isDead() && !other.isInsideZone(ZoneId.PEACE) && !isFriendOf(me, other) && (other.getLevel() <= me.getLevel()) && redAlone(other) && (Rnd.get(100) < 25))
				{
					_nextRedHunt = nowRed + RED_HUNT_GAP_MS;
					AiChronicle.note(_bot.getName(), _bot.getName() + _bot.getPersona().g(" бросился", " бросилась") + " на убийцу с красным именем " + other.getName(), 1);
					if (dbg())
					{
						dbg("RED HUNT " + other.getName() + " Lv" + other.getLevel() + " karma " + other.getKarma() + ": alone, not stronger - the next one not before " + (RED_HUNT_GAP_MS / 60_000) + " min");
					}
					engage(other, "охотится на убийцу " + other.getName());
					return;
				}
			}
		}
		if (!"PREDATOR".equals(stance))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		if (now < _nextPkCheck)
		{
			return;
		}
		_nextPkCheck = now + PK_CHECK_MS;
		final double chance = (AiLife.pkPerHour() / 60.0) * (0.5 + t.aggression());
		if (Rnd.nextDouble() >= chance)
		{
			return;
		}
		Player victim = null;
		for (Player other : World.getVisibleObjectsInRange(me, Player.class, SEE_RANGE))
		{
			if (other.isDead() || other.isInsideZone(ZoneId.PEACE) || (other.getKarma() > 0) || (other.getPvpFlag() != 0) || isFriendOf(me, other) || other.isInDuel() || other.isOnEvent())
			{
				continue;
			}
			final int diff = other.getLevel() - me.getLevel();
			if ((diff > 2) || (diff < -10) || (other.getCurrentHpPercent() < 30))
			{
				continue;
			}
			final boolean isBot = AiBotManager.getInstance().isBot(other);
			if (!isBot && !AiLife.mayPk(_bot.getPersona().affinity(other.getName())))
			{
				continue;
			}
			if ((victim == null) || (other.getCurrentHp() < victim.getCurrentHp()))
			{
				victim = other;
			}
		}
		if (victim != null)
		{
			if (dbg())
			{
				dbg("PK decision: attacks innocent " + victim.getName() + " Lv" + victim.getLevel() + " (chance " + String.format("%.3f", chance) + "/min, aggression " + t.aggression() + ")");
			}
			_bot.getPersona().remember(_bot.getPersona().g("решил", "решила") + " пролить кровь " + victim.getName() + _bot.getPersona().g(" — просто потому что мог", " — просто потому что могла"), victim.getName());
			engage(victim, "напал на " + victim.getName() + " (PK)", true);
		}
	}
}
