package cr0s.javara.ai.states;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.ai.Squad;
import cr0s.javara.ai.StateMachine.IState;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.util.Pos;

/**
 * The base protection squad. It pulls in idle armed units from the base and
 * fights enemies inside the base. Unlike an attack squad it does not chase
 * enemies across the map: a target that leaves the base is dropped, and once
 * the base has been quiet for a while the squad disbands and its units go
 * back to the idle pool, ready for the next attack force.
 */
public class GroundDefendState extends GroundStateBase implements IState {

    /** Updates (of 30 ticks) without an enemy in the base before standing down. */
    static final int QUIET_UPDATES_BEFORE_DISBAND = 6;
    /** How far past the base radius (in cells) defenders may follow a target. */
    static final int PURSUIT_MARGIN_CELLS = 6;

    private int quietUpdates;

    @Override
    public void activate(Squad squad) {
        this.quietUpdates = 0;
    }

    @Override
    public void tick(Squad squad) {
        AIPlayer bot = squad.getBot();
        bot.recruitDefenders(squad);

        if (!squad.isValid()) {
            return;
        }

        Pos spawn = bot.getPlayerSpawnPoint();
        EntityActor threat = bot.findBaseThreat(squad);

        if (threat == null) {
            if (++this.quietUpdates >= QUIET_UPDATES_BEFORE_DISBAND) {
                bot.disbandSquad(squad);
            }
            return;
        }
        this.quietUpdates = 0;

        EntityActor current = squad.targetIsValid() && squad.getTarget().getTargetEntity() instanceof EntityActor t ? t : null;
        double leash = (bot.baseThreatRadius + PURSUIT_MARGIN_CELLS) * 24.0;
        boolean currentTooFar = current != null && spawn != null && current.getPosition().distanceTo(spawn) > leash;

        if (current == null || currentTooFar) {
            squad.setTarget(threat);
        } else {
            squad.orderAttack(true);
        }
    }

    @Override
    public void deactivate(Squad squad) {
    }
}
