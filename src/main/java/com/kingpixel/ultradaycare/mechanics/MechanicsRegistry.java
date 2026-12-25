package com.kingpixel.ultradaycare.mechanics;

import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareAbility;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareCountry;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareEggMoves;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareForm;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareInciense;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareMirrorHerb;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareNature;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCarePokeBall;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCarePokemon;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareShiny;
import com.kingpixel.ultradaycare.mechanics.pokemon.DaycareIvs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Manages registration and config-driven loading of daycare breeding mechanics per mode.
 */
public final class MechanicsRegistry {

  private MechanicsRegistry() {
  }

  public static void registerMechanic(String modeId, Mechanics mechanic) {
    if (mechanic == null) {
      return;
    }
    List<Mechanics> list = UltraDaycare.registeredModeMechanics
      .computeIfAbsent(modeId.toLowerCase(), k -> new ArrayList<>());
    if (!list.contains(mechanic)) {
      list.add(mechanic);
    }
  }

  public static void registerMechanic(Mechanics mechanic) {
    registerMechanic("pokemon", mechanic);
    registerMechanic("pokemmo", mechanic);
  }

  public static <T extends Mechanics> T getActiveMechanic(Class<T> clazz) {
    for (Mechanics mechanic : UltraDaycare.mechanics) {
      if (clazz.isInstance(mechanic)) {
        return clazz.cast(mechanic);
      }
    }
    return null;
  }

  public static List<Mechanics> getActiveMechanics() {
    String activeModeId = UltraDaycare.getActiveMode().getId().toLowerCase();
    return UltraDaycare.modeMechanics.getOrDefault(activeModeId, Collections.emptyList());
  }

  public static void registerDefaults() {
    if (!UltraDaycare.registeredModeMechanics.isEmpty()) {
      return;
    }

    registerSharedMechanics("pokemon");
    registerMechanic("pokemon", new DaycareIvs());

    registerSharedMechanics("pokemmo");
    registerMechanic("pokemmo", createPokeMmoIvsMechanic());
  }

  public static void reloadActiveMechanics() {
    UltraDaycare.modeMechanics.clear();

    UltraDaycare.registeredModeMechanics.forEach((modeId, templates) -> {
      List<Mechanics> activeList = new ArrayList<>();
      for (Mechanics mechanic : templates) {
        Mechanics instance = mechanic.getInstance(modeId);
        if (instance != null) {
          activeList.add(instance);
        }
      }
      activeList.removeIf(Objects::isNull);
      activeList.removeIf(mechanic -> {
        if (mechanic instanceof DayCarePokemon || mechanic instanceof DayCareForm) {
          return false;
        }
        return !mechanic.isActive();
      });
      UltraDaycare.modeMechanics.put(modeId, activeList);
    });

    UltraDaycare.mechanics.clear();
    UltraDaycare.mechanics.addAll(getActiveMechanics());

    List<String> activeNames = new ArrayList<>();
    for (Mechanics mechanic : UltraDaycare.mechanics) {
      activeNames.add(mechanic.fileName());
    }
    UltraDaycare.LOGGER.info("Active mechanics:\n- {}", String.join("\n- ", activeNames));
  }

  private static void registerSharedMechanics(String modeId) {
    registerMechanic(modeId, new DayCarePokemon());
    registerMechanic(modeId, new DayCareForm());
    registerMechanic(modeId, new DayCareAbility());
    registerMechanic(modeId, new DayCareEggMoves());
    registerMechanic(modeId, new DayCareMirrorHerb());
    registerMechanic(modeId, new DayCareNature());
    registerMechanic(modeId, new DayCareCountry());
    registerMechanic(modeId, new DayCareShiny());
    registerMechanic(modeId, new DayCarePokeBall());
    registerMechanic(modeId, new DayCareInciense());
  }

  private static Mechanics createPokeMmoIvsMechanic() {
    return new com.kingpixel.ultradaycare.mechanics.pokemmo.DaycareIvs();
  }
}
