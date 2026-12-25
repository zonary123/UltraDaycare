package com.kingpixel.ultradaycare.events;

import com.cobblemon.mod.common.api.Priority;
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.api.properties.CustomPokemonProperty;
import com.cobblemon.mod.common.battles.actor.PlayerBattleActor;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.kingpixel.cobbleutils.util.Utils;
import com.kingpixel.ultradaycare.DataPackDaycare;
import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.application.DaycareStorageService;
import com.kingpixel.ultradaycare.application.PlayerGeolocationService;
import com.kingpixel.ultradaycare.application.PlayerPokemonSanitizer;
import com.kingpixel.ultradaycare.commands.CommandTree;
import com.kingpixel.ultradaycare.config.IncubatorConfig;
import com.kingpixel.ultradaycare.database.DatabaseClient;
import com.kingpixel.ultradaycare.mechanics.Mechanics;
import com.kingpixel.ultradaycare.models.Plot;
import com.kingpixel.ultradaycare.models.User;
import com.kingpixel.ultradaycare.properties.BreedablePropertyType;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import kotlin.Unit;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.function.IntFunction;

/**
 * Registers all Fabric/Architectury and Cobblemon event listeners for UltraDaycare.
 */
public final class DaycareEventListeners {

  private DaycareEventListeners() {
  }

  public static void register() {
    registerLifecycleEvents();
    registerPlayerEvents();
    registerCobblemonEvents();
  }

  private static void registerLifecycleEvents() {
    CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) ->
      CommandTree.register(dispatcher, registry)
    );

    LifecycleEvent.SERVER_STARTED.register(DaycareEventListeners::onServerStarted);
    LifecycleEvent.SERVER_STOPPING.register(server -> {
      if (UltraDaycare.database != null) {
        UltraDaycare.database.disconnect();
      }
    });
  }

  private static void onServerStarted(MinecraftServer server) {
    DataPackDaycare.installDatapack(server, "ultradaycare_datapack");
    UltraDaycare.load();

    int plotSlots = UltraDaycare.config.getSlotPlots().size();
    for (int i = 0; i < plotSlots; i++) {
      UltraDaycare.hasPermission(server.getCommandSource(), Plot.plotPermission(i), 4);
    }

    int incubatorSlots = UltraDaycare.config.getIncubators().getSlots().size();
    for (int i = 0; i < incubatorSlots; i++) {
      UltraDaycare.hasPermission(server.getCommandSource(), IncubatorConfig.incubatorSlotPermission(i), 4);
    }

    CustomPokemonProperty.Companion.register(BreedablePropertyType.getInstance());
  }

  private static void registerPlayerEvents() {
    PlayerEvent.PLAYER_JOIN.register(DaycareEventListeners::onPlayerJoin);
    PlayerEvent.PLAYER_QUIT.register(DaycareEventListeners::onPlayerQuit);
  }

  private static void onPlayerJoin(ServerPlayerEntity player) {
    UltraDaycare.database.find(player).whenComplete((user, throwable) -> {
      if (throwable != null) {
        UltraDaycare.LOGGER.error("Error loading user {}", player.getName().getString(), throwable);
        return;
      }

      User loadedUser = user != null ? user : new User(player);
      DatabaseClient.USERS.put(player.getUuid(), loadedUser);
      loadedUser.setConnectedTime(System.currentTimeMillis());

      boolean countryUpdated = PlayerGeolocationService.applyOrResolveCountry(player, loadedUser);
      initializePlayerProfileOnMainThread(player, loadedUser, countryUpdated);
    });
  }

  private static void initializePlayerProfileOnMainThread(
    ServerPlayerEntity player,
    User loadedUser,
    boolean initialUpdate
  ) {
    DaycareStorageService.runOnMainThread(player, () -> {
      boolean update = initialUpdate;
      PlayerPokemonSanitizer.fixPlayer(player);

      int numPlots = resolveAllowedSlotCount(
        player,
        UltraDaycare.config.getSlotPlots().size(),
        Plot::plotPermission
      );
      if (loadedUser.check(numPlots, player)) {
        update = true;
      }

      int numIncubators = resolveAllowedSlotCount(
        player,
        UltraDaycare.config.getIncubators().getSlots().size(),
        IncubatorConfig::incubatorSlotPermission
      );
      if (loadedUser.checkIncubators(numIncubators, player)) {
        update = true;
      }

      if (loadedUser.fix(player)) {
        update = true;
      }

      long now = System.currentTimeMillis();
      long lastActive = loadedUser.getLastActiveTime();
      if (lastActive > 0) {
        long elapsed = now - lastActive;
        for (Plot plot : loadedUser.getPlots()) {
          plot.checkOfflineBreeding(player, loadedUser, elapsed);
        }
      }
      loadedUser.setLastActiveTime(now);

      if (update) {
        loadedUser.markDirty();
      }
      loadedUser.save();
    });
  }

  private static int resolveAllowedSlotCount(
    ServerPlayerEntity player,
    int maxSlots,
    IntFunction<String> permissionResolver
  ) {
    int count = 1;
    for (int i = 0; i < maxSlots; i++) {
      if (UltraDaycare.hasPermission(player, permissionResolver.apply(i), 4)) {
        count = i + 1;
      }
    }
    return count;
  }

  private static void onPlayerQuit(ServerPlayerEntity player) {
    User user = UltraDaycare.database.getUser(player);
    if (user != null) {
      user.setConnectedTime(0);
      user.setLastActiveTime(System.currentTimeMillis());
      user.save().thenRun(() -> DatabaseClient.USERS.invalidate(player.getUuid()));
    }
  }

  private static void registerCobblemonEvents() {
    CobblemonEvents.BATTLE_STARTED_PRE.subscribe(Priority.HIGHEST, evt -> {
      for (BattleActor actor : evt.getBattle().getActors()) {
        if (actor instanceof PlayerBattleActor playerBattleActor) {
          var pokemons = playerBattleActor.getPokemonList();
          pokemons.removeIf(pokemon -> pokemon.getOriginalPokemon().getSpecies().showdownId().equals("egg"));
          if (pokemons.isEmpty()) {
            evt.cancel();
          }
        }
      }
      return Unit.INSTANCE;
    });

    CobblemonEvents.POKEMON_CAPTURED.subscribe(Priority.HIGHEST, evt -> {
      PlayerPokemonSanitizer.fixBreedable(evt.getPokemon());
      return Unit.INSTANCE;
    });

    CobblemonEvents.EVOLUTION_COMPLETE.subscribe(Priority.NORMAL, evt -> {
      PlayerPokemonSanitizer.fixBreedable(evt.getPokemon());
      return Unit.INSTANCE;
    });

    CobblemonEvents.POKEMON_SENT_PRE.subscribe(Priority.HIGHEST, evt -> {
      Pokemon pokemon = evt.getPokemon();
      PlayerPokemonSanitizer.fixBreedable(pokemon);
      if (pokemon.getSpecies().showdownId().equals("egg")) {
        evt.cancel();
      }
      return Unit.INSTANCE;
    });

    CobblemonEvents.POKEMON_ENTITY_SPAWN.subscribe(Priority.LOWEST, evt -> {
      var pokemonEntity = evt.getEntity();
      var pokemon = pokemonEntity.getPokemon();
      if (!pokemon.isWild() || !UltraDaycare.config.isSpawnEggWorld()) {
        return Unit.INSTANCE;
      }
      if (pokemon.getSpecies().showdownId().equals("egg")) {
        return Unit.INSTANCE;
      }
      if (Utils.getRandom().nextInt(UltraDaycare.config.getRaritySpawnEgg()) == 0) {
        var egg = PokemonProperties.Companion.parse("egg").create();
        for (Mechanics mechanic : UltraDaycare.mechanics) {
          mechanic.createEgg(null, pokemon, egg);
        }
        egg.getPersistentData().putBoolean(UltraDaycare.TAG_SPAWNED, true);
        pokemonEntity.speed = 0;
        pokemonEntity.setAiDisabled(true);
        pokemonEntity.setPokemon(egg);
      }
      return Unit.INSTANCE;
    });
  }
}
