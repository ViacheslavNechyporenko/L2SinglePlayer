/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 08.12 (owner quiz 08.12): who an aggression skill of a player (Aggression, Hate Aura, Shield Slam...) may pull when the target is a
 * player or a summon. Monsters, raid bosses and NPC casters are not checked here: GetAgro / TargetMe / TargetMeProbability pull them as in
 * the stock files. Not an effect - it is not registered in handlers\EffectMasterHandler.java; the three effects compile it through the
 * script source path. Comes with the datapack overlay (setup\10_server_rules, section 3).
 */
package handlers.skill.effects;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.groups.CommandChannel;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * The order of the checks follows Player#checkPvpSkill: the same duel / Olympiad game first, then the peace zone, the party, the arena,
 * the clan and the siege side; a target that is neither flagged, red nor at a mutual war is never pulled (a white player stays white).
 */
public class AggroRule
{
	private AggroRule()
	{
	}

	/**
	 * @param effector the caster of the skill
	 * @param effected the creature the skill lands on
	 * @return {@code true} if the effected may be pulled: always when either side is not a player (nor a player's summon), never when it is
	 *         the caster himself (or his own summon), otherwise as {@link #allowed} says.
	 */
	public static boolean pulls(Creature effector, Creature effected)
	{
		final Player caster = (effector == null) ? null : effector.asPlayer();
		if (caster == null)
		{
			return true;
		}

		final Player target = (effected == null) ? null : effected.asPlayer();
		if (target == null)
		{
			return true;
		}

		if (caster == target)
		{
			return false;
		}

		final boolean sameDuel = caster.isInDuel() && target.isInDuel() && (caster.getDuelId() == target.getDuelId());
		final boolean sameOlympiad = caster.isInOlympiadMode() && target.isInOlympiadMode() && (caster.getOlympiadGameId() == target.getOlympiadGameId());
		final boolean peace = effected.isInsideZone(ZoneId.PEACE);
		final boolean sameParty = caster.isInParty() && target.isInParty() && (caster.getParty().getLeader() == target.getParty().getLeader());
		final CommandChannel channel = caster.isInParty() ? caster.getParty().getCommandChannel() : null;
		final boolean sameChannel = (channel != null) && channel.containsPlayer(target);
		final boolean siegeZone = caster.isInsideZone(ZoneId.SIEGE) && target.isInsideZone(ZoneId.SIEGE);
		final boolean arena = caster.isInsideZone(ZoneId.PVP) && target.isInsideZone(ZoneId.PVP) && !caster.isInsideZone(ZoneId.SIEGE) && !target.isInsideZone(ZoneId.SIEGE);
		final Clan casterClan = caster.getClan();
		final Clan targetClan = target.getClan();
		final boolean sameClan = (casterClan != null) && (targetClan != null) && (caster.getClanId() == target.getClanId());
		final boolean sameAlly = (caster.getAllyId() > 0) && (caster.getAllyId() == target.getAllyId());
		final boolean siegeFriend = caster.isSiegeFriend(target);
		final boolean mutualWar = (casterClan != null) && (targetClan != null) && casterClan.isAtWarWith(targetClan.getId()) && targetClan.isAtWarWith(casterClan.getId());
		final boolean flagged = (target.getPvpFlag() > 0) || (target.getKarma() > 0);
		return allowed(sameDuel, sameOlympiad, peace, sameParty, sameChannel, arena, sameClan, sameAlly, siegeFriend, siegeZone, mutualWar, flagged);
	}

	/**
	 * The rule itself, on plain facts (owner quiz 08.12).
	 * @param sameDuel the caster and the target fight the same duel
	 * @param sameOlympiad the caster and the target are in the same Olympiad game
	 * @param peace the target stands in a peace zone
	 * @param sameParty the target is in the caster's party
	 * @param sameChannel the target is in the caster's command channel
	 * @param arena both stand in a PvP zone that is not a siege zone (an arena)
	 * @param sameClan the target is of the caster's clan
	 * @param sameAlly the target is of the caster's alliance
	 * @param siegeFriend the target is on the caster's side of a siege
	 * @param siegeZone both stand in a siege zone
	 * @param mutualWar the clans of the two are at war with each other (both ways)
	 * @param flagged the target has a PvP flag or karma
	 * @return {@code true} if the target may be pulled
	 */
	static boolean allowed(boolean sameDuel, boolean sameOlympiad, boolean peace, boolean sameParty, boolean sameChannel, boolean arena, boolean sameClan, boolean sameAlly, boolean siegeFriend, boolean siegeZone, boolean mutualWar, boolean flagged)
	{
		if (sameDuel || sameOlympiad)
		{
			return true;
		}

		if (peace)
		{
			return false;
		}

		if (sameParty || sameChannel)
		{
			return false;
		}

		// Owner (08.12): never a clan mate or an ally outside a duel / the Olympiad - an arena included (the core lets it there).
		if (sameClan || sameAlly || siegeFriend)
		{
			return false;
		}

		if (arena)
		{
			return true;
		}

		if (siegeZone)
		{
			return true;
		}

		if (mutualWar)
		{
			return true;
		}

		return flagged;
	}
}
