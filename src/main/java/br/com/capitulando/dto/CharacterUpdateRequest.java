package br.com.capitulando.dto;

import br.com.capitulando.model.Character;
import br.com.capitulando.model.Race;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;

public class CharacterUpdateRequest extends Character {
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
