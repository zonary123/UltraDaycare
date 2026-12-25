package com.kingpixel.ultradaycare.application;

import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.kingpixel.cobbleutils.Model.CobbleUtilsTags;
import com.kingpixel.cobbleutils.util.PlayerUtils;
import com.kingpixel.cobbleutils.util.PokemonUtils;
import com.kingpixel.cobbleutils.util.TypeMessage;
import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCareCountry;
import com.kingpixel.ultradaycare.models.Plot;
import com.kingpixel.ultradaycare.models.User;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Validates and normalizes player party/PC Pokemon state (egg restrictions, breedable flags,
 * country tags, and illegal ability fixes).
 */
public final class PlayerPokemonSanitizer {

  private PlayerPokemonSanitizer() {
  }

  public static void fixPlayer(ServerPlayerEntity player) {
    DaycareStorageService.runOnMainThread(player, () -> {
      User user = UltraDaycare.database.getUser(player);
      var party = Cobblemon.INSTANCE.getStorage().getParty(player);

      moveRestrictedPartyEggs(player, user, party);

      String country = user != null ? user.getCountry() : null;
      sanitizeCollection(party, country);

      var pc = Cobblemon.INSTANCE.getStorage().getPC(player);
      if (pc != null) {
        sanitizeCollection(pc, country);
      }
    });
  }

  public static void fixBreedable(Pokemon pokemon) {
    boolean isNotBreedable = Plot.isNotBreedable(pokemon);
    var nbt = pokemon.getPersistentData();
    boolean builderOverride = nbt.getBoolean(CobbleUtilsTags.BREEDABLE_BUILDER_TAG);

    if (isNotBreedable) {
      setBreedable(pokemon, false);
      return;
    }

    if (!builderOverride) {
      setBreedable(pokemon, true);
    }
  }

  public static synchronized void setBreedable(Pokemon pokemon, boolean value) {
    pokemon.getPersistentData().putBoolean(CobbleUtilsTags.BREEDABLE_TAG, value);
  }

  public static synchronized boolean isBreedable(Pokemon pokemon) {
    return pokemon.getPersistentData().getBoolean(CobbleUtilsTags.BREEDABLE_TAG);
  }

  private static void moveRestrictedPartyEggs(ServerPlayerEntity player, User user, Iterable<Pokemon> party) {
    if (user == null
      || !UltraDaycare.config.getIncubators().isEnabled()
      || !UltraDaycare.config.getIncubators().isRestrictEggsInParty()) {
      return;
    }

    List<Pokemon> partyEggs = new ArrayList<>();
    for (Pokemon pokemon : party) {
      if (pokemon != null && "egg".equalsIgnoreCase(pokemon.showdownId())) {
        partyEggs.add(pokemon);
      }
    }

    var partyStore = Cobblemon.INSTANCE.getStorage().getParty(player);
    for (Pokemon egg : partyEggs) {
      if (partyStore.remove(egg)) {
        user.getStoredEggs().add(egg);
        user.markDirty();
        PlayerUtils.sendMessage(
          player,
          "&eEggs cannot be held directly in your party. Your egg was transferred to Incubator storage (/incubators).",
          UltraDaycare.language.getPrefix(),
          TypeMessage.CHAT
        );
      }
    }
  }

  private static void sanitizeCollection(Iterable<Pokemon> pokemons, String country) {
    boolean fixIllegalAbilities = UltraDaycare.config.isFixIlegalAbilities();
    for (Pokemon pokemon : pokemons) {
      if (pokemon == null) {
        continue;
      }
      fixBreedable(pokemon);
      fixCountryInfo(pokemon, country);
      if (fixIllegalAbilities) {
        PokemonUtils.isLegalAbility(pokemon);
      }
    }
  }

  private static void fixCountryInfo(Pokemon pokemon, String country) {
    if (country == null) {
      return;
    }
    if (!pokemon.getPersistentData().contains(DayCareCountry.TAG)) {
      pokemon.getPersistentData().putString(DayCareCountry.TAG, country);
    }
  }
}
