package br.com.capitulando.dto;

import br.com.capitulando.model.Creature;
import br.com.capitulando.model.Race;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;

public class CreatureUpdateRequest extends Creature {
    private boolean raceProvided;

    @Override
    @JsonSetter("race")
    public void setRace(Race race) {
        super.setRace(race);
        raceProvided = true;
    }

    @JsonIgnore
    public boolean isRaceProvided() {
        return raceProvided;
    }
}
