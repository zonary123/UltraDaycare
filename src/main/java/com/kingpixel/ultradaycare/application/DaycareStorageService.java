package com.kingpixel.ultradaycare.application;

import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.api.storage.party.PlayerPartyStore;
import com.cobblemon.mod.common.api.storage.pc.PCStore;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.kingpixel.cobbleutils.CobbleUtils;
import com.kingpixel.cobbleutils.util.PlayerUtils;
import com.kingpixel.cobbleutils.util.TypeMessage;
import com.kingpixel.ultradaycare.UltraDaycare;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Coordinates all player Party and PC operations on the Minecraft main server thread,
 * preventing Pokémon or egg loss when storage is full and eliminating off-thread storage races.
 */
public final class DaycareStorageService {
  private static final long MAIN_THREAD_TIMEOUT_SECONDS = 5L;

  private DaycareStorageService() {
  }

  @Nullable
  public static MinecraftServer resolveServer(@Nullable ServerPlayerEntity player) {
    if (player != null && player.getServer() != null) {
      return player.getServer();
    }
    return CobbleUtils.server;
  }

  public static <T> T callOnMainThread(@Nullable ServerPlayerEntity player,
                                       @NotNull Supplier<T> action,
                                       T fallbackValue) {
    MinecraftServer server = resolveServer(player);
    if (server == null) {
      return fallbackValue;
    }
    if (server.isOnThread()) {
      try {
        return action.get();
      } catch (Exception e) {
        UltraDaycare.LOGGER.error("Error executing daycare storage action on main thread: ", e);
        return fallbackValue;
      }
    }
    if (!server.isRunning()) {
      return fallbackValue;
    }
    try {
      return server.submit(action).get(MAIN_THREAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      UltraDaycare.LOGGER.error("Interrupted waiting for main-thread daycare storage action: ", e);
      return fallbackValue;
    } catch (ExecutionException | TimeoutException e) {
      UltraDaycare.LOGGER.error("Failed waiting for main-thread daycare storage action: ", e);
      return fallbackValue;
    }
  }

  public static boolean runOnMainThread(@Nullable ServerPlayerEntity player, @NotNull Runnable action) {
    return callOnMainThread(player, () -> {
      action.run();
      return true;
    }, false);
  }

  public static boolean hasSpace(@Nullable PlayerPartyStore party, @Nullable PCStore pc) {
    if (party == null) {
      return false;
    }
    if (party.getFirstAvailablePosition() != null) {
      return true;
    }
    return pc != null && pc.getFirstAvailablePosition() != null;
  }

  public static boolean hasStorageSpace(@Nullable ServerPlayerEntity player) {
    if (player == null) {
      return false;
    }
    return callOnMainThread(player, () -> {
      PlayerPartyStore party = Cobblemon.INSTANCE.getStorage().getParty(player);
      PCStore pc = Cobblemon.INSTANCE.getStorage().getPC(player);
      return hasSpace(party, pc);
    }, false);
  }

  public static boolean givePokemon(@Nullable ServerPlayerEntity player, @Nullable Pokemon pokemon) {
    return givePokemon(player, pokemon, true);
  }

  public static boolean givePokemon(@Nullable ServerPlayerEntity player,
                                    @Nullable Pokemon pokemon,
                                    boolean notifyIfFull) {
    if (player == null || pokemon == null) {
      return false;
    }
    return callOnMainThread(player, () -> {
      PlayerPartyStore party = Cobblemon.INSTANCE.getStorage().getParty(player);
      PCStore pc = Cobblemon.INSTANCE.getStorage().getPC(player);
      if (!hasSpace(party, pc)) {
        if (notifyIfFull) {
          notifyStorageFull(player);
        }
        return false;
      }
      boolean added = party.add(pokemon);
      if (!added && notifyIfFull) {
        notifyStorageFull(player);
      }
      return added;
    }, false);
  }

  @Nullable
  public static Pokemon findInStorage(@Nullable ServerPlayerEntity player, @Nullable UUID pokemonUuid) {
    if (player == null || pokemonUuid == null) {
      return null;
    }
    return callOnMainThread(player, () -> {
      PlayerPartyStore party = Cobblemon.INSTANCE.getStorage().getParty(player);
      Pokemon inParty = party.get(pokemonUuid);
      if (inParty != null) {
        return inParty;
      }
      PCStore pc = Cobblemon.INSTANCE.getStorage().getPC(player);
      return pc != null ? pc.get(pokemonUuid) : null;
    }, null);
  }

  public static boolean removeFromStorage(@Nullable ServerPlayerEntity player, @Nullable Pokemon pokemon) {
    if (player == null || pokemon == null) {
      return false;
    }
    return removeByUuid(player, pokemon.getUuid()) != null;
  }

  @Nullable
  public static Pokemon removeByUuid(@Nullable ServerPlayerEntity player, @Nullable UUID pokemonUuid) {
    if (player == null || pokemonUuid == null) {
      return null;
    }
    return callOnMainThread(player, () -> {
      PlayerPartyStore party = Cobblemon.INSTANCE.getStorage().getParty(player);
      Pokemon inParty = party.get(pokemonUuid);
      if (inParty != null && party.remove(inParty)) {
        return inParty;
      }
      PCStore pc = Cobblemon.INSTANCE.getStorage().getPC(player);
      if (pc != null) {
        Pokemon inPc = pc.get(pokemonUuid);
        if (inPc != null && pc.remove(inPc)) {
          return inPc;
        }
      }
      return null;
    }, null);
  }

  @NotNull
  public static List<Pokemon> snapshotParty(@Nullable ServerPlayerEntity player,
                                            @NotNull Predicate<Pokemon> filter) {
    if (player == null) {
      return List.of();
    }
    return callOnMainThread(player, () -> {
      List<Pokemon> result = new ArrayList<>();
      for (Pokemon pokemon : Cobblemon.INSTANCE.getStorage().getParty(player)) {
        if (pokemon != null && filter.test(pokemon)) {
          result.add(pokemon);
        }
      }
      return result;
    }, List.of());
  }

  @NotNull
  public static List<Pokemon> snapshotPartyAndPc(@Nullable ServerPlayerEntity player,
                                                 @NotNull Predicate<Pokemon> filter) {
    if (player == null) {
      return List.of();
    }
    return callOnMainThread(player, () -> {
      List<Pokemon> result = new ArrayList<>();
      for (Pokemon pokemon : Cobblemon.INSTANCE.getStorage().getParty(player)) {
        if (pokemon != null && filter.test(pokemon)) {
          result.add(pokemon);
        }
      }
      PCStore pc = Cobblemon.INSTANCE.getStorage().getPC(player);
      if (pc != null) {
        for (Pokemon pokemon : pc) {
          if (pokemon != null && filter.test(pokemon)) {
            result.add(pokemon);
          }
        }
      }
      return result;
    }, List.of());
  }

  public static void notifyStorageFull(@Nullable ServerPlayerEntity player) {
    if (player == null || UltraDaycare.language == null) {
      return;
    }
    String message = UltraDaycare.language.getMessageStorageFull();
    if (message == null || message.isEmpty()) {
      return;
    }
    PlayerUtils.sendMessage(
      player,
      message,
      UltraDaycare.language.getPrefix(),
      TypeMessage.CHAT
    );
  }
}
