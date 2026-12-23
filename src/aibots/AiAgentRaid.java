/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095 (owner 21.12: "take the nine of the group at once and kill the raid boss, then write how to do it"): the commander of a raid and the
 * rules of a fight with a boss that hold without any model. A body file: core getters of the boss and the squad are read here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * AiRaid drives every member; this file tells it the tactic ({@link AiAgentGuides.Tactic}): of the commander while he leads this raid, else the one
 * the owner has approved, else {@link #byCode} - what the boss's own skills ask for. The commander is a mission of AiAgent that holds nobody: it
 * changes the tactic every few seconds of the fight and may give any member its own command.
 */
final class AiAgentRaid
{
	private static final long EVERY_MS = 10_000;
	private static final int QUESTIONS = 70;
	/** The strong model plans before the fight and writes the end; the quick one watches the fight between. */
	private static final int STRONG_FIRST = 3;
	/** Raids a day the agent commands of its own accord. */
	private static final int RAIDS_A_DAY = 12;
	private static final long LAST_WORD_MS = 3 * 60_000L;
	/** A step beyond the reach of the boss's aura, units; an aura wider than this is not walked away from. */
	private static final int BEYOND = 120;
	private static final int AURA_MAX = 700;
	/** A squad that needs more minutes than this for the boss's HP is too weak for him. */
	static final int LONG_MIN = 10;
	/** The tank below this HP percent: the buffer waits, the healer looks at him first. */
	private static final int TANK_LOW = 70;

	/** clan -> the commander's tactic of its raid now. */
	private static final Map<Integer, AiAgentGuides.Tactic> LIVE = new ConcurrentHashMap<>();
	private static final Map<Integer, RaidWork> WORKS = new ConcurrentHashMap<>();
	private static final java.util.ArrayDeque<Long> LED = new java.util.ArrayDeque<>();

	private AiAgentRaid()
	{
	}

	// ---------------------------------------------------------------- the rules (pure)

	/** Pure: the hits of a warrior a second with shots, by the core's formula of a physical attack (70 x pAtk / pDef, x 2 with shots). */
	static double warrior(double pAtk, double speed, double pDef)
	{
		return ((70 * pAtk * 2) / Math.max(1, pDef)) * (speed / 500);
	}

	/** Pure: a mage: 91 x sqrt(mAtk) x power / mDef, x 2 with shots, a cast of about 4 s at speed 333. */
	static double mage(double mAtk, double speed, double power, double mDef)
	{
		return ((91 * Math.sqrt(mAtk) * power * 2) / Math.max(1, mDef)) * (speed / (333 * 4));
	}

	/** Pure: minutes the squad needs for so much HP; what is lost on walking, dying and healing - about a third. */
	static double minutes(double hp, double perSecond)
	{
		return perSecond <= 0 ? 999 : hp / (perSecond * 0.65) / 60;
	}

	/** Pure: how much worse a boss is in the choice of the clan for taking so long. */
	static double tooLong(double minutes)
	{
		return minutes <= LONG_MIN ? 0 : Math.min(60, (minutes - LONG_MIN) * 3);
	}

	/** Pure: may a buffer buff in the middle of the fight. {@code tankPct}, {@code worstPct} - HP of the tank and of the weakest member. */
	static boolean rebuffs(String rule, double tankPct, double worstPct, boolean onTank)
	{
		return switch (rule)
		{
			case "never" -> false;
			case "always" -> true;
			case "tank" -> onTank;
			default -> (tankPct >= TANK_LOW) && (worstPct >= 50);
		};
	}

	/** Pure: "far=250; melee=in; focus=guards; rebuff=calm; heal=70" over the tactic; {@code null} - not understood. */
	static AiAgentGuides.Tactic change(AiAgentGuides.Tactic t, String words)
	{
		int far = t.far();
		String melee = t.melee();
		String focus = t.focus();
		String rebuff = t.rebuff();
		int heal = t.heal();
		for (String part : words.split(";"))
		{
			final int eq = part.indexOf('=');
			if (eq < 0)
			{
				if (part.isBlank())
				{
					continue;
				}
				return null;
			}
			final String value = part.substring(eq + 1).trim();
			switch (part.substring(0, eq).trim().toLowerCase(Locale.ROOT))
			{
				case "far" -> far = Math.max(0, Math.min(AURA_MAX + BEYOND, AiAgentRun.number(value, far)));
				case "melee" -> melee = value.toLowerCase(Locale.ROOT);
				case "focus" -> focus = value;
				case "rebuff" -> rebuff = value.toLowerCase(Locale.ROOT);
				case "heal" -> heal = Math.max(0, Math.min(95, AiAgentRun.number(value, heal)));
				default ->
				{
					return null;
				}
			}
		}
		if (!List.of("", "in", "out").contains(melee) || !List.of("", "always", "calm", "tank", "never").contains(rebuff))
		{
			return null;
		}
		return new AiAgentGuides.Tactic(t.boss(), t.name(), t.state(), far, melee, focus, rebuff, heal, t.text(), t.tries(), t.wins(), t.at());
	}

	// ---------------------------------------------------------------- the tactic (AiRaid asks)

	/** How far the boss's skills around himself reach (a stun, a cancel of buffs, a burst), 0 - he has none one can walk out of. */
	static int aura(Npc boss)
	{
		int reach = 0;
		for (Skill s : boss.getTemplate().getSkills().values())
		{
			if (s.isActive() && ((s.getTargetType() == TargetType.AURA) || (s.getTargetType() == TargetType.FRONT_AURA)) && (s.getEffectPoint() <= 0) && (s.getAffectRange() <= AURA_MAX))
			{
				reach = Math.max(reach, s.getAffectRange());
			}
		}
		return reach;
	}

	private static AiAgentGuides.Tactic byCode(Npc boss)
	{
		final int aura = aura(boss);
		return new AiAgentGuides.Tactic(boss.getId(), boss.getName(), AiAgentGuides.State.DRAFT, aura > 0 ? aura + BEYOND : 0, "", "", "calm", 0, "", 0, 0, 0);
	}

	static AiAgentGuides.Tactic tactic(AiRaid.Raid r, Npc boss)
	{
		final AiAgentGuides.Tactic live = LIVE.get(r.clanId);
		if ((live != null) && (live.boss() == r.bossId))
		{
			return live;
		}
		final AiAgentGuides.Tactic known = AiAgentGuides.tactic(r.bossId);
		return known != null ? known : byCode(boss);
	}

	/** Run 21.12 (Talakin): the healer and the mages stood in the boss's stun - those who work from afar step out of his reach. @return it moves or waits outside */
	static boolean stepOut(AiBot bot, Player me, AiRaid.Raid r, Npc boss, AiRaid.Role role)
	{
		final AiAgentGuides.Tactic t = tactic(r, boss);
		if ((t.far() <= 0) || (role == AiRaid.Role.TANK) || me.isCastingNow() || me.isMovementDisabled())
		{
			return false;
		}
		final boolean ranged = (role == AiRaid.Role.HEALER) || (role == AiRaid.Role.BUFFER) || AiGroup.isMystic(me) || AiTactics.hasRanged(me);
		final boolean out = !ranged && t.melee().equals("out");
		final double d = me.calculateDistance2D(boss);
		if ((!ranged && !out) || (d >= t.far()))
		{
			return out;
		}
		final double a = d < 1 ? 0 : Math.atan2(me.getY() - boss.getY(), me.getX() - boss.getX());
		final int to = t.far() + 60;
		return bot.go(boss.getX() + (int) (Math.cos(a) * to), boss.getY() + (int) (Math.sin(a) * to), me.getZ(), 40, "выходит из ауры " + r.bossName) != AiMove.Result.BLOCKED;
	}

	/** Run 21.12: the only healer cast Might while the tank had 49 % HP. */
	static boolean mayRebuff(AiRaid.Raid r, Npc boss, AiRaid.Role on)
	{
		double tank = 100;
		double worst = 100;
		for (AiBot b : AiRaid.members(r))
		{
			final Player p = b.getPlayer();
			if ((p == null) || p.isDead())
			{
				continue;
			}
			worst = Math.min(worst, p.getCurrentHpPercent());
			if (r.roles.get(b.getName()) == AiRaid.Role.TANK)
			{
				tank = Math.min(tank, p.getCurrentHpPercent());
			}
		}
		return rebuffs(tactic(r, boss).rebuff(), tank, worst, on == AiRaid.Role.TANK);
	}

	/** The HP percent below which a member is healed: the tactic's or the code's own. */
	static double healLine(AiRaid.Raid r, Npc boss, double own)
	{
		final int t = tactic(r, boss).heal();
		return t > 0 ? t : own;
	}

	/** The target the tactic names, {@code null} - as the code decides. */
	static Creature focus(AiRaid.Raid r, Npc boss)
	{
		final String focus = tactic(r, boss).focus().trim();
		if (focus.isEmpty() || focus.equalsIgnoreCase("guards"))
		{
			return null; // The guards first is the code's own way.
		}
		if (focus.equalsIgnoreCase("boss"))
		{
			return boss;
		}
		final String q = AiKb.norm(focus);
		return World.getNearestVisibleObjectInRange(boss, Monster.class, 1500, m -> !m.isDead() && AiKb.norm(m.getName()).contains(q));
	}

	/** Seconds of damage the squad has a second at this boss: the attack of every member against his defence. */
	static double perSecond(List<Player> squad, Npc boss)
	{
		double sum = 0;
		for (Player p : squad)
		{
			if (AiGroup.isHealer(p) || AiGroup.isBuffer(p))
			{
				continue;
			}
			if (AiGroup.isMystic(p))
			{
				double power = 0;
				for (Skill s : p.getAllSkills())
				{
					power = s.isActive() && s.isMagic() && s.isDamage() ? Math.max(power, s.getPower()) : power;
				}
				sum += mage(p.getMAtk(null, null), p.getMAtkSpd(), power, boss.getMDef(null, null));
			}
			else
			{
				sum += warrior(p.getPAtk(null), p.getPAtkSpd(), boss.getPDef(null));
			}
		}
		return sum;
	}

	/** The choice of a boss (AiRaid.candidates): a squad that would hit him for half an hour takes a weaker one. */
	static double penalty(List<Player> squad, Npc boss)
	{
		return tooLong(minutes(boss.getMaxHp(), perSecond(squad, boss)));
	}

	// ---------------------------------------------------------------- the commander

	/** The raid stands at its rally and buffs. */
	static void begins(AiRaid.Raid r)
	{
		final Npc boss = AiRaid.boss(r.bossId);
		final AiBot lead = AiBotManager.getInstance().getBot(r.partyLeader);
		final long now = System.currentTimeMillis();
		if ((boss == null) || (lead == null) || (lead.getPlayer() == null) || (r.epicId > 0) || !WORKS.isEmpty() || (AiCloud.tutorDrives() <= 0))
		{
			return;
		}
		synchronized (LED)
		{
			LED.removeIf(t -> (now - t) > 86_400_000L);
			if (LED.size() >= RAIDS_A_DAY)
			{
				return;
			}
		}
		final RaidWork work = new RaidWork(r, boss);
		WORKS.put(r.clanId, work);
		if (!AiAgent.work(lead, work))
		{
			WORKS.remove(r.clanId, work);
			return;
		}
		synchronized (LED)
		{
			LED.addLast(now);
		}
		AiAgent.journal("командую рейдом на " + r.bossName + " (" + r.roles.size() + " бойцов)");
	}

	/** The raid is over (AiRaid.end). */
	static void ended(AiRaid.Raid r, boolean won, String why)
	{
		final RaidWork w = WORKS.get(r.clanId);
		if ((w != null) && (w._raid == r))
		{
			w.ended(won, why);
		}
	}

	private static final class RaidWork implements AiAgent.Work
	{
		private static final String HOW = "Это рейд: ты командир отряда. Бойцами управляет код (танк держит, хилы лечат, урон бьёт), ты меняешь тактику и видишь бой каждые несколько секунд.\n" //
			+ "Команды рейда: tactic far=<единиц>; melee=in|out; focus=boss|guards|<имя моба>; rebuff=always|calm|tank|never; heal=<процент> - можно одно поле. far - на каком расстоянии от босса держатся хилы, баферы, маги и лучники (дальше радиуса его умений вокруг себя, ближе своей дальности); melee=out - ближний бой отходит из ауры (например, пока босс копит удар); focus - кого бить уроном; rebuff - когда баферу обновлять бафы в бою; heal - лечить ниже этого процента. retreat - отвести отряд, если бой проигран.\n" //
			+ "Отдельному бойцу можно дать обычную команду (who - его имя): отойти, применить умение, встать на место; после неё он вернётся в общий бой.\n" //
			+ "До боя: посчитай, чем босс опасен (умения, свита, урон, время боя), и задай тактику. Скрипт поведения ищи find <имя или номер> | scripts/ai. В бою отвечай коротко и только когда надо что-то менять: пустой cmds и state go - так держать.\n" //
			+ "Когда рейд окончен: done при победе, failed при поражении; report - инструкция отряду против этого босса на будущее: состав, места, порядок целей, что делать на его умения, чего не делать, хватает ли силы.";
		private final AiRaid.Raid _raid;
		private final Npc _boss;
		private final long _since = System.currentTimeMillis();
		private volatile String _end;
		private volatile boolean _won;
		private volatile long _endedAt;
		private boolean _asked;

		RaidWork(AiRaid.Raid r, Npc boss)
		{
			_raid = r;
			_boss = boss;
			final AiAgentGuides.Tactic known = AiAgentGuides.known(r.bossId);
			LIVE.put(r.clanId, known != null ? known : byCode(boss));
		}

		void ended(boolean won, String why)
		{
			_won = won;
			_endedAt = System.currentTimeMillis();
			_end = (won ? "ПОБЕДА" : "ПОРАЖЕНИЕ") + ": " + why;
		}

		@Override
		public String title()
		{
			return "рейд на " + _raid.bossName;
		}

		@Override
		public String head()
		{
			final StringBuilder sb = new StringBuilder("ЗАДАЧА: победить рейдового босса ").append(_raid.bossName).append(" (номер ").append(_raid.bossId).append(", ").append(_raid.bossLevel).append(" ур.) с наименьшими потерями и записать инструкцию.\n").append(HOW).append('\n');
			sb.append("Босс: HP ").append((int) _boss.getMaxHp()).append(", защита ").append((int) _boss.getPDef(null)).append(" физ / ").append((int) _boss.getMDef(null, null)).append(" маг, атака ").append((int) _boss.getPAtk(null)).append(" физ / ").append((int) _boss.getMAtk(null, null)).append(" маг.\nЕго умения:\n");
			for (Skill s : _boss.getTemplate().getSkills().values())
			{
				sb.append("- ").append(s.getId()).append(' ').append(s.getName()).append(s.isPassive() ? " (пассивное)" : ", цель " + s.getTargetType() + (s.getAffectRange() > 0 ? ", радиус " + s.getAffectRange() : "") + (s.getCastRange() > 0 ? ", дальность " + s.getCastRange() : "") + (s.isDebuff() ? ", дебаф" : "") + (s.isDamage() ? ", урон" : "") + ", перезарядка " + (s.getReuseDelay() / 1000) + " с").append('\n');
			}
			final List<Player> squad = new ArrayList<>();
			sb.append("Отряд:\n");
			for (AiBot b : AiRaid.members(_raid))
			{
				final Player p = b.getPlayer();
				squad.add(p);
				sb.append("- ").append(b.getName()).append(": ").append(_raid.roles.get(b.getName())).append(", ").append(AiGroup.className(p)).append(' ').append(p.getLevel()).append(" ур., HP ").append(p.getMaxHp()).append(", MP ").append(p.getMaxMp()).append(", физ. защита ").append((int) p.getPDef(null)).append(", оружие ").append(AiAct.weaponText(p)).append('\n');
			}
			final double dps = perSecond(squad, _boss);
			sb.append("Расчёт: урон отряда около ").append((int) dps).append(" в секунду, на босса уйдёт около ").append((int) Math.ceil(minutes(_boss.getMaxHp(), dps))).append(" мин.\n");
			final AiAgentGuides.Tactic t = tactic(_raid, _boss);
			sb.append("Тактика сейчас: ").append(AiAgentGuides.words(t)).append(". Прошлых попыток с тобой: ").append(t.tries()).append(", побед ").append(t.wins()).append('.').append(t.text().isBlank() ? "" : "\nТвоя прошлая инструкция: " + t.text());
			return sb.append("\nВывод клана из прошлых рейдов: ").append(AiRaidReview.note(_raid.clanId, _raid.bossId)).toString();
		}

		@Override
		public String status()
		{
			if (_end != null)
			{
				_asked = true;
				return "РЕЙД ОКОНЧЕН. " + _end + ". Заверши: done или failed с инструкцией в report и уроком в lesson.";
			}
			final StringBuilder sb = new StringBuilder("Фаза ").append(_raid.phase).append(", ").append((System.currentTimeMillis() - _raid.phaseAt) / 1000).append(" с. ").append(_raid.bossName).append(": HP ").append((int) _boss.getCurrentHpPercent()).append("%, бьёт ").append(name(_boss.getTarget() instanceof Creature c ? c : null)).append(". Тактика: ").append(AiAgentGuides.words(tactic(_raid, _boss))).append('\n');
			int guards = 0;
			for (Monster m : World.getVisibleObjectsInRange(_boss, Monster.class, 1500))
			{
				if (AiRaidReview.guard(m, _boss) && !m.isDead())
				{
					guards++;
					sb.append("охрана ").append(m.getName()).append(" HP ").append((int) m.getCurrentHpPercent()).append("% бьёт ").append(name(AiBot.victimOf(m))).append("; ");
				}
			}
			sb.append("охраны живо ").append(guards).append('\n');
			for (AiBot b : AiRaid.members(_raid))
			{
				final Player p = b.getPlayer();
				sb.append(b.getName()).append(' ').append(_raid.roles.get(b.getName())).append(": ").append(p.isDead() ? "МЁРТВ" : "HP " + (int) p.getCurrentHpPercent() + "% MP " + (int) p.getCurrentMpPercent() + "%").append(", до босса ").append((int) p.calculateDistance2D(_boss)).append(p.isStunned() ? ", в стане" : "").append(p.getTarget() == null ? "" : ", цель " + p.getTarget().getName()).append('\n');
			}
			return sb.toString();
		}

		private static String name(Creature c)
		{
			return c == null ? "никого" : c.getName();
		}

		@Override
		public String command(String who, String cmd)
		{
			if (cmd.equals("retreat"))
			{
				if (_end != null)
				{
					return "рейд уже окончен";
				}
				AiRaid.retreatNow(_raid, "командир отвёл отряд");
				return "отряд отходит";
			}
			if (!cmd.startsWith("tactic "))
			{
				return null;
			}
			final AiAgentGuides.Tactic t = change(tactic(_raid, _boss), cmd.substring(7));
			if (t == null)
			{
				return "не вышло: не понял тактику «" + cmd.substring(7) + "»";
			}
			LIVE.put(_raid.clanId, t);
			return "принято: " + AiAgentGuides.words(t);
		}

		@Override
		public boolean may(AiBot bot)
		{
			return (_end == null) && _raid.roles.containsKey(bot.getName());
		}

		@Override
		public boolean takesLead()
		{
			return false;
		}

		@Override
		public AiAgentRun.Right right(AiBot bot)
		{
			return AiAgentRun.Right.HONEST;
		}

		@Override
		public int quest()
		{
			return 0;
		}

		@Override
		public long everyMs()
		{
			return (_end != null) && !_asked ? 1 : EVERY_MS;
		}

		@Override
		public int maxSteps()
		{
			return Math.min(QUESTIONS, AiCloud.agentSteps());
		}

		@Override
		public boolean strong(int steps, int failed)
		{
			return (steps < STRONG_FIRST) || (_end != null);
		}

		@Override
		public String gone()
		{
			return (_endedAt > 0) && ((System.currentTimeMillis() - _endedAt) > LAST_WORD_MS) ? "рейд давно окончен" : (System.currentTimeMillis() - _since) > (45 * 60_000L) ? "слишком долго" : null;
		}

		@Override
		public void over(boolean ok, String report, String lesson, String why)
		{
			final AiAgentGuides.Tactic t = tactic(_raid, _boss);
			LIVE.remove(_raid.clanId);
			WORKS.remove(_raid.clanId, this);
			if (_end == null)
			{
				AiAgent.journal("рейд на " + _raid.bossName + ": командование закончено раньше боя (" + why + ")");
				return;
			}
			AiAgentGuides.keep(new AiAgentGuides.Tactic(t.boss(), _raid.bossName, t.state(), t.far(), t.melee(), t.focus(), t.rebuff(), t.heal(), report.isBlank() ? t.text() : report, 0, 0, 0), _won);
			if (!lesson.isBlank())
			{
				for (String name : _raid.roles.keySet())
				{
					final AiBot b = AiBotManager.getInstance().getBot(name);
					if (b != null)
					{
						b.getPersona().addLesson("командир рейда", lesson);
					}
				}
			}
			AiAgent.journal("рейд на " + _raid.bossName + ": " + _end + ". " + report);
		}
	}
}
