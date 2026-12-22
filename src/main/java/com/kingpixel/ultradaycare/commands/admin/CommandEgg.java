package com.kingpixel.ultradaycare.commands.admin;

import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.command.argument.PokemonPropertiesArgumentType;
import com.kingpixel.cobbleutils.api.PermissionApi;
import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.application.DaycareStorageService;
import com.kingpixel.ultradaycare.mechanics.Mechanics;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;

import java.util.List;

/**
 * @author Carlos Varas Alonso - 05/04/2025 2:19
 */
public class CommandEgg {
  public static void register(CommandDispatcher<ServerCommandSource> dispatcher, LiteralArgumentBuilder<ServerCommandSource> base) {
    dispatcher.register(
      base
        .then(
          CommandManager.literal("egg")
            .requires(source -> PermissionApi.hasPermission(source, List.of("cobbledaycare.admin", "cobbledaycare" +
              ".egg"), 4))
            .then(
              CommandManager.argument("player", EntityArgumentType.players())
                .then(
                  CommandManager.argument("pokemon", PokemonPropertiesArgumentType.Companion.properties())
                    .executes(context -> {
                        var players = EntityArgumentType.getPlayers(context, "player");
                        var pokemonProps = PokemonPropertiesArgumentType.Companion.getPokemonProperties(context, "pokemon");

                        for (var player : players) {
                          DaycareStorageService.runOnMainThread(player, () -> {
                            if (!DaycareStorageService.hasStorageSpace(player)) {
                              DaycareStorageService.notifyStorageFull(player);
                              return;
                            }
                            var pokemon = pokemonProps.create();
                            var egg = PokemonProperties.Companion.parse("egg").create();
                            for (Mechanics mechanic : UltraDaycare.mechanics) {
                              mechanic.createEgg(player, pokemon, egg);
                            }
                            DaycareStorageService.givePokemon(player, egg, true);
                          });
                        }
                        return 1;
                      }
                    )
                )
            )
        )
    );

  }
}
