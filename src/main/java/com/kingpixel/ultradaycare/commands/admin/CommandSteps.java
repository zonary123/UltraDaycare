package com.kingpixel.ultradaycare.commands.admin;

import com.cobblemon.mod.common.pokemon.Pokemon;
import com.kingpixel.cobbleutils.api.PermissionApi;
import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.application.DaycareStorageService;
import com.kingpixel.ultradaycare.models.EggData;
import com.kingpixel.ultradaycare.models.User;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;

import java.util.List;

/**
 * @author Carlos Varas Alonso - 05/04/2025 2:03
 */
public class CommandSteps {
  public static void register(CommandDispatcher<ServerCommandSource> dispatcher, LiteralArgumentBuilder<ServerCommandSource> base) {
    dispatcher.register(
      base
        .then(
          CommandManager.literal("steps")
            .requires(source -> PermissionApi.hasPermission(source, List.of("cobbledaycare.admin", "cobbledaycare" +
              ".reload"), 4))
            .then(
              CommandManager.argument("player", EntityArgumentType.players())
                .then(
                  CommandManager.argument("amount", IntegerArgumentType.integer(1))
                    .executes(context -> {
                      var players = EntityArgumentType.getPlayers(context, "player");
                      int amount = IntegerArgumentType.getInteger(context, "amount");
                      for (var player : players) {
                        DaycareStorageService.runOnMainThread(player, () -> {
                          User user = UltraDaycare.database.getUser(player);
                          if (user == null) {
                            return;
                          }
                          List<Pokemon> partyEggs = DaycareStorageService.snapshotParty(
                            player,
                            pokemon -> "egg".equals(pokemon.showdownId())
                          );
                          for (Pokemon egg : partyEggs) {
                            EggData.steps(player, egg, amount, user);
                          }
                        });
                      }
                      return 1;
                    })
                )
            )
        )
    );

  }
}
