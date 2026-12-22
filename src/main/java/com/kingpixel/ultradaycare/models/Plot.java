package com.kingpixel.ultradaycare.models;

import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.api.pokemon.egg.EggGroup;
import com.cobblemon.mod.common.battles.BattleRegistry;
import com.cobblemon.mod.common.pokemon.Gender;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.kingpixel.cobbleutils.Model.CobbleUtilsTags;
import com.kingpixel.cobbleutils.api.EconomyApi;
import com.kingpixel.cobbleutils.api.PermissionApi;
import com.kingpixel.cobbleutils.util.PlayerUtils;
import com.kingpixel.cobbleutils.util.PokemonUtils;
import com.kingpixel.cobbleutils.util.TypeMessage;
import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.application.DaycareStorageService;
import com.kingpixel.ultradaycare.mechanics.Mechanics;
import com.kingpixel.ultradaycare.mechanics.pokemon.DayCarePokemon;
import lombok.Data;
import lombok.ToString;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * @author Carlos Varas Alonso - 31/01/2025 1:17
 */
@Data
@ToString
public class Plot {
  public static final String FERTILITY_TAG = "fertility";

  private Pokemon male;
  private Pokemon female;
  private CopyOnWriteArrayList<Pokemon> eggs;
  private long timeToHatch;
  private long canOpen;

  // New economy and training state
  private double malePendingXp;
  private double femalePendingXp;
  private boolean breedingPaid;
  private boolean eggProducedSincePayment;

  public Plot() {
    this.male = null;
    this.female = null;
    this.eggs = new CopyOnWriteArrayList<>();
    this.timeToHatch = 0;
    this.canOpen = 0;
    this.malePendingXp = 0;
    this.femalePendingXp = 0;
    this.breedingPaid = false;
    this.eggProducedSincePayment = false;
  }

  public static boolean isNotBreedable(Pokemon pokemon) {
    return pokemon.getForm().getEggGroups().contains(EggGroup.UNDISCOVERED)
      || UltraDaycare.config.getBlackList().isBlackListed(pokemon);
  }

  public static String plotPermission(int i) {
    return "ultradaycare.plot." + (i + 1);
  }

  public synchronized void setMale(Pokemon male) {
    if (this.male != male) {
      this.malePendingXp = 0;
    }
    this.male = male;
  }

  public synchronized void setFemale(Pokemon female) {
    if (this.female != female) {
      this.femalePendingXp = 0;
    }
    this.female = female;
  }

  private boolean isDitto(Pokemon pokemon) {
    if (pokemon == null) {
      return false;
    }
    return pokemon.getForm().getEggGroups().contains(EggGroup.DITTO);
  }

  public synchronized boolean canBreed(Pokemon pokemon, SelectGender gender) {
    if (pokemon == null) {
      return false;
    }
    UltraDaycare.fixBreedable(pokemon);
    if (isNotBreedable(pokemon)) {
      return false;
    }
    Pokemon other = gender == SelectGender.MALE ? female : male;

    boolean otherIsDitto = isDitto(other);
    boolean pokemonIsDitto = isDitto(pokemon);
    if (pokemonIsDitto && otherIsDitto) {
      return UltraDaycare.config.isDobbleDitto();
    }
    if (!pokemon.getPersistentData().getBoolean(CobbleUtilsTags.BREEDABLE_TAG)) {
      return false;
    }
    Gender pokemonGender = pokemon.getGender();
    if (gender == SelectGender.MALE) {
      if (!pokemonGender.equals(Gender.MALE) && !pokemonGender.equals(Gender.GENDERLESS) && !otherIsDitto) {
        return false;
      }
    } else {
      if (!pokemonGender.equals(Gender.FEMALE) && !pokemonGender.equals(Gender.GENDERLESS) && !otherIsDitto) {
        return false;
      }
    }
    if (other == null) {
      return true;
    }
    if (other.getGender().equals(Gender.GENDERLESS)) {
      if (otherIsDitto) {
        return true;
      }
      return pokemonIsDitto;
    }
    if (pokemon.getGender().equals(Gender.GENDERLESS) && !pokemon.getForm().getEggGroups().contains(EggGroup.DITTO)) {
      return false;
    }
    for (EggGroup eggGroup : pokemon.getForm().getEggGroups()) {
      if (other.getForm().getEggGroups().contains(eggGroup)
        || pokemon.getForm().getEggGroups().contains(EggGroup.DITTO)) {
        return true;
      }
    }
    return false;
  }

  public synchronized void setTime(ServerPlayerEntity player) {
    if (hasTwoParents()) {
      long cooldown = PlayerUtils.getCooldown(UltraDaycare.config.getCooldowns(), UltraDaycare.config.getCooldown(), player);
      timeToHatch = System.currentTimeMillis() + cooldown;
    } else {
      timeToHatch = 0;
    }
  }

  public boolean hasEggs() {
    return !eggs.isEmpty();
  }

  public boolean hasTwoParents() {
    return male != null && female != null;
  }

  public boolean notParents() {
    return male == null && female == null;
  }

  public boolean giveEggs(ServerPlayerEntity player) {
    if (player == null || !hasEggs()) {
      return false;
    }
    return DaycareStorageService.callOnMainThread(player, () -> giveEggsOnMainThread(player), false);
  }

  private synchronized boolean giveEggsOnMainThread(ServerPlayerEntity player) {
    if (!hasEggs()) {
      return false;
    }
    List<Pokemon> delivered = new ArrayList<>();
    User user = UltraDaycare.database != null ? UltraDaycare.database.getUser(player) : null;
    boolean restrict = UltraDaycare.config.getIncubators().isEnabled()
      && UltraDaycare.config.getIncubators().isRestrictEggsInParty();

    for (Pokemon egg : eggs) {
      if (egg == null) {
        delivered.add(null);
        continue;
      }
      if (restrict && user != null) {
        user.getStoredEggs().add(egg);
        user.markDirty();
        PlayerUtils.sendMessage(
          player,
          "&aEgg added to your Incubator storage! Use /incubators to manage it.",
          UltraDaycare.language.getPrefix(),
          TypeMessage.CHAT
        );
        delivered.add(egg);
      } else {
        if (!DaycareStorageService.givePokemon(player, egg, true)) {
          break;
        }
        delivered.add(egg);
      }
    }

    boolean anyDelivered = false;
    for (Pokemon egg : delivered) {
      eggs.remove(egg);
      if (egg != null) {
        anyDelivered = true;
      }
    }
    return anyDelivered;
  }

  public boolean check(ServerPlayerEntity player) {
    return false;
  }

  private boolean hasCooldown() {
    return timeToHatch > System.currentTimeMillis();
  }

  public int limitEggs(ServerPlayerEntity player) {
    int limit = 1;
    for (Map.Entry<String, Integer> limitEgg : UltraDaycare.config.getLimitEggs().entrySet()) {
      if (limit > limitEgg.getValue()) {
        continue;
      }
      if (UltraDaycare.hasPermission(player, limitEgg.getKey(), 4) ||
        PermissionApi.hasPermission(player, "cobbleutils.breeding." + limitEgg.getValue(), 4)) {
        limit = limitEgg.getValue();
      }
    }
    return limit;
  }

  public synchronized void checkRefund(ServerPlayerEntity player) {
    if (UltraDaycare.config.isEnableBreedingFee() && breedingPaid && !eggProducedSincePayment) {
      EconomyApi.addMoney(
        player.getUuid(),
        BigDecimal.valueOf(UltraDaycare.config.getBreedingFeePrice()),
        UltraDaycare.config.getEconomyUse()
      );
      PlayerUtils.sendMessage(
        player,
        UltraDaycare.language.getMessageBreedingEntranceRefunded()
          .replace("%price%", String.valueOf(UltraDaycare.config.getBreedingFeePrice())),
        UltraDaycare.language.getPrefix(),
        TypeMessage.CHAT
      );
    }
    this.breedingPaid = false;
    this.eggProducedSincePayment = false;
  }

  public synchronized void addFemale(ServerPlayerEntity player, Pokemon female) {
    checkRefund(player);
    setFemale(female);
    setTime(player);
  }

  public synchronized void addMale(ServerPlayerEntity player, Pokemon male) {
    checkRefund(player);
    setMale(male);
    setTime(player);
  }

  public synchronized void checkOfflineBreeding(ServerPlayerEntity player, User user, long elapsedMillis) {
    if (!UltraDaycare.getActiveMode().isPassiveBreedingEnabled()) {
      return;
    }
    if (!UltraDaycare.config.isEnableOfflineBreeding()) {
      return;
    }
    if (!hasTwoParents()) {
      return;
    }
    if (UltraDaycare.config.isEnableBreedingFee() && !breedingPaid) {
      return;
    }

    long interval = UltraDaycare.config.getOfflineBreedingInterval().toMillis();
    if (interval <= 0) {
      return;
    }

    long checks = elapsedMillis / interval;
    if (checks <= 0) {
      return;
    }

    int maxOffline = UltraDaycare.config.getMaxOfflineEggsPerPlot();
    int currentEggs = eggs.size();
    int limit = limitEggs(player);

    for (int i = 0; i < checks && currentEggs < limit && (i < maxOffline); i++) {
      Pokemon egg = createEgg(player);
      eggs.add(egg);
      currentEggs++;
      eggProducedSincePayment = true;
      user.markDirty();
    }
  }

  public boolean checkEgg(ServerPlayerEntity player, User user) {
    if (player == null || user == null) {
      return false;
    }
    return DaycareStorageService.callOnMainThread(player, () -> checkEggOnMainThread(player, user), false);
  }

  private synchronized boolean checkEggOnMainThread(ServerPlayerEntity player, User user) {
    try {
      boolean update = false;

      if (!UltraDaycare.getActiveMode().isPassiveBreedingEnabled()) {
        return false;
      }

      if (!hasTwoParents()) {
        return false;
      }

      if (UltraDaycare.config.isEnableBreedingFee() && !breedingPaid) {
        return false;
      }

      int index = user.getPlots().indexOf(this) + 1;
      if (eggs.size() >= limitEggs(player)) {
        return false;
      }

      boolean femaleCanBreed = canBreed(female, SelectGender.FEMALE);
      boolean maleCanBreed = canBreed(male, SelectGender.MALE);

      MinecraftServer server = DaycareStorageService.resolveServer(player);
      DynamicRegistryManager registryManager = server != null ? server.getRegistryManager() : DynamicRegistryManager.EMPTY;

      if (!femaleCanBreed) {
        Pokemon pokemonFemale = female.clone(false, registryManager);
        if (DaycareStorageService.givePokemon(player, pokemonFemale, true)) {
          PlayerUtils.sendMessage(
            player,
            PokemonUtils.replace(UltraDaycare.language.getMessageRemovedFemale(), female)
              .replace("%plot%", String.valueOf(index)),
            UltraDaycare.language.getPrefix(),
            TypeMessage.CHAT
          );
          checkRefund(player);
          setFemale(null);
          user.markDirty();
          update = true;
        }
      }

      if (!maleCanBreed) {
        Pokemon pokemonMale = male.clone(false, registryManager);
        if (DaycareStorageService.givePokemon(player, pokemonMale, true)) {
          PlayerUtils.sendMessage(
            player,
            PokemonUtils.replace(UltraDaycare.language.getMessageRemovedMale(), male)
              .replace("%plot%", String.valueOf(index)),
            UltraDaycare.language.getPrefix(),
            TypeMessage.CHAT
          );
          checkRefund(player);
          setMale(null);
          user.markDirty();
          update = true;
        }
      }

      if (!maleCanBreed || !femaleCanBreed) {
        return update;
      }

      fixCooldown(player);
      if (!hasCooldown()) {
        Pokemon egg = createEgg(player);
        if (!egg.getSpecies().showdownId().equals("egg")) {
          PlayerUtils.sendMessage(
            player,
            "You need install the datapacks to use this feature",
            UltraDaycare.language.getPrefix(),
            TypeMessage.CHAT
          );
        } else {
          if (user.isNotifyCreateEgg()) {
            List<Pokemon> pokemons = List.of(male, female, egg);
            PlayerUtils.sendMessage(
              player,
              PokemonUtils.replace(
                UltraDaycare.language.getMessageEggCreated()
                  .replace("%pokemon3%", egg.getPersistentData().getString(DayCarePokemon.TAG_POKEMON)),
                pokemons
              ),
              UltraDaycare.language.getPrefix(),
              TypeMessage.CHAT
            );
          }

          deliverOrStoreNewEgg(player, user, egg);

          update = true;
          eggProducedSincePayment = true;
          processFertility(male);
          processFertility(female);
          setTime(player);
        }
      }
      if (update) {
        user.markDirty();
      }
      return update;
    } catch (Exception e) {
      UltraDaycare.LOGGER.error("Error updating plot breeding: ", e);
      return false;
    }
  }

  private void deliverOrStoreNewEgg(ServerPlayerEntity player, User user, Pokemon egg) {
    if (!UltraDaycare.hasPermission(player, "ultradaycare.autoclaim", 4)) {
      eggs.add(egg);
      return;
    }
    boolean restrict = UltraDaycare.config.getIncubators().isEnabled()
      && UltraDaycare.config.getIncubators().isRestrictEggsInParty();
    if (restrict) {
      user.getStoredEggs().add(egg);
      return;
    }
    if (!DaycareStorageService.givePokemon(player, egg, false)) {
      eggs.add(egg);
    }
  }

  private synchronized void fixCooldown(ServerPlayerEntity player) {
    long correctCooldown = PlayerUtils.getCooldown(
      UltraDaycare.config.getCooldowns(),
      UltraDaycare.config.getCooldown(),
      player
    );
    long correctTimeToHatch = System.currentTimeMillis() + correctCooldown;
    if (timeToHatch > correctTimeToHatch) {
      timeToHatch = correctTimeToHatch;
    }
  }

  public synchronized Pokemon createEgg(ServerPlayerEntity player) {
    Pokemon egg = PokemonProperties.Companion.parse("egg").create();
    egg.setUuid(UUID.randomUUID());
    EggBuilder eggBuilder = EggBuilder.builder()
      .firstEvolution(female)
      .egg(egg)
      .female(female)
      .male(male)
      .player(player)
      .build();
    for (Mechanics mechanic : UltraDaycare.mechanics) {
      try {
        if (mechanic.isActive()) {
          mechanic.applyEgg(eggBuilder);
        }
      } catch (Exception e) {
        UltraDaycare.LOGGER.error("Error applying mechanic " + mechanic.getClass().getSimpleName() + ": ", e);
      }
    }
    return egg;
  }

  private void processFertility(Pokemon pokemon) {
    if (pokemon == null || !UltraDaycare.config.isEnableFertility()) {
      return;
    }

    var nbt = pokemon.getPersistentData();
    int fertility = nbt.contains(FERTILITY_TAG) ? nbt.getInt(FERTILITY_TAG) : UltraDaycare.config.getMaxFertility();
    fertility = Math.max(0, fertility - 1);
    nbt.putInt(FERTILITY_TAG, fertility);

    if (fertility <= 0) {
      UltraDaycare.setBreedable(pokemon, false);
      nbt.putBoolean(CobbleUtilsTags.BREEDABLE_BUILDER_TAG, true);
    }
  }

  public boolean addPokemon(ServerPlayerEntity player,
                            Pokemon pokemon,
                            SelectGender gender,
                            User user) {
    if (player == null || pokemon == null || gender == null || user == null) {
      return false;
    }
    return DaycareStorageService.callOnMainThread(player, () -> {
      if (BattleRegistry.getBattleByParticipatingPlayer(player) != null) {
        return false;
      }
      synchronized (this) {
        if (!canBreed(pokemon, gender)) {
          return false;
        }
        Pokemon removedPokemon = DaycareStorageService.removeByUuid(player, pokemon.getUuid());
        if (removedPokemon == null) {
          return false;
        }
        Pokemon existingParent = gender == SelectGender.FEMALE ? female : male;
        if (existingParent != null && !DaycareStorageService.givePokemon(player, existingParent, true)) {
          DaycareStorageService.givePokemon(player, removedPokemon, false);
          return false;
        }
        if (gender == SelectGender.FEMALE) {
          addFemale(player, removedPokemon);
        } else {
          addMale(player, removedPokemon);
        }
        user.markDirty();
        user.save();
        return true;
      }
    }, false);
  }
}
