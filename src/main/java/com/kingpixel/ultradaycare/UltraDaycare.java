package com.kingpixel.ultradaycare;

import com.cobblemon.mod.common.pokemon.Pokemon;
import com.kingpixel.cobbleutils.CobbleUtils;
import com.kingpixel.cobbleutils.api.PermissionApi;
import com.kingpixel.cobbleutils.util.UtilsFile;
import com.kingpixel.cobbleutils.util.UtilsLogger;
import com.kingpixel.cobbleutils.util.async.AsyncContext;
import com.kingpixel.cobbleutils.util.async.UtilsAsync;
import com.kingpixel.ultradaycare.api.DaycareMode;
import com.kingpixel.ultradaycare.api.DaycareRegistry;
import com.kingpixel.ultradaycare.api.PokeMMODaycareMode;
import com.kingpixel.ultradaycare.api.PokemonDaycareMode;
import com.kingpixel.ultradaycare.application.PlayerPokemonSanitizer;
import com.kingpixel.ultradaycare.config.Config;
import com.kingpixel.ultradaycare.config.Language;
import com.kingpixel.ultradaycare.database.DatabaseClient;
import com.kingpixel.ultradaycare.database.DatabaseClientFactory;
import com.kingpixel.ultradaycare.events.DaycareEventListeners;
import com.kingpixel.ultradaycare.mechanics.Mechanics;
import com.kingpixel.ultradaycare.mechanics.MechanicsRegistry;
import com.kingpixel.ultradaycare.tasks.TaskDayCare;
import com.kingpixel.ultradaycare.util.MigrationService;
import net.fabricmc.api.ModInitializer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Main mod entry point for UltraDaycare.
 *
 * @author Carlos Varas Alonso - 23/07/2024 9:24
 */
public class UltraDaycare implements ModInitializer {
  public static final String MOD_ID = "ultradaycare";
  public static final String MOD_NAME = "UltraDaycare";
  public static final String TAG_SPAWNED = "spawned";
  public static final String PATH = "/config/ultradaycare/";
  public static final String PATH_MODULES = PATH + "modules/";
  public static final Logger LOGGER = UtilsLogger.getLogger(MOD_NAME);

  public static final List<Mechanics> mechanics = new ArrayList<>();
  public static final Map<String, List<Mechanics>> modeMechanics = new HashMap<>();
  public static final Map<String, List<Mechanics>> registeredModeMechanics = new HashMap<>();

  private static final TaskDayCare TASK_DAY_CARE = new TaskDayCare();

  public static DatabaseClient database;
  public static Config config = new Config();
  public static Language language = new Language();
  private static Path path;

  @Override
  public void onInitialize() {
    load();
    DaycareEventListeners.register();
    scheduleSaveTask();
  }

  public static void load() {
    MigrationService.migrate();
    DaycareRegistry.registerMode(new PokemonDaycareMode());
    DaycareRegistry.registerMode(new PokeMMODaycareMode());
    MechanicsRegistry.registerDefaults();
    CobbleUtils.info(MOD_ID, "UltraDaycare");
    UtilsFile.extractWiki(UltraDaycare.class, getPath());
    config.init();
    language.init();
    MechanicsRegistry.reloadActiveMechanics();
    DatabaseClientFactory.createDatabaseClient(config.getDataBase());
  }

  public static Path getPath() {
    if (path == null) {
      path = CobbleUtils.getPath().resolve(MOD_ID);
    }
    return path;
  }

  public static AsyncContext getAsyncContext() {
    return UtilsAsync.createContext(MOD_ID, MOD_NAME);
  }

  public static DaycareMode getActiveMode() {
    DaycareMode mode = DaycareRegistry.getMode(config.getDaycareMode());
    return mode != null ? mode : DaycareRegistry.getMode("pokemon");
  }

  public static boolean hasPermission(ServerCommandSource source, String permission, int level) {
    if (PermissionApi.hasPermission(source, permission, level)) {
      return true;
    }
    return permission.startsWith(MOD_ID)
      && PermissionApi.hasPermission(source, permission.replace(MOD_ID, "cobbledaycare"), level);
  }

  public static boolean hasPermission(ServerPlayerEntity player, String permission, int level) {
    if (PermissionApi.hasPermission(player, permission, level)) {
      return true;
    }
    return permission.startsWith(MOD_ID)
      && PermissionApi.hasPermission(player, permission.replace(MOD_ID, "cobbledaycare"), level);
  }

  public static void registerMechanic(String modeId, Mechanics mechanic) {
    MechanicsRegistry.registerMechanic(modeId, mechanic);
  }

  public static void registerMechanic(Mechanics mechanic) {
    MechanicsRegistry.registerMechanic(mechanic);
  }

  public static <T extends Mechanics> T getActiveMechanic(Class<T> clazz) {
    return MechanicsRegistry.getActiveMechanic(clazz);
  }

  public static List<Mechanics> getActiveMechanics() {
    return MechanicsRegistry.getActiveMechanics();
  }

  public static void fixBreedable(Pokemon pokemon) {
    PlayerPokemonSanitizer.fixBreedable(pokemon);
  }

  public static void setBreedable(Pokemon pokemon, boolean value) {
    PlayerPokemonSanitizer.setBreedable(pokemon, value);
  }

  public static boolean isBreedable(Pokemon pokemon) {
    return PlayerPokemonSanitizer.isBreedable(pokemon);
  }

  private static void scheduleSaveTask() {
    getAsyncContext().scheduleAtFixedRate(() -> {
      if (database != null) {
        database.saveAll();
      }
    }, 0, 30, TimeUnit.SECONDS);
  }

  public record UserInfo(String country, String countryCode, String language) {
  }
}
