/*
 * PlayerVaultsX
 * Copyright (C) 2013 Trent Hensler
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.drtshock.playervaults.commands;

import com.drtshock.playervaults.PlayerVaults;
import com.drtshock.playervaults.vaultmanagement.DatabaseManager;
import com.drtshock.playervaults.vaultmanagement.RedisManager;
import com.drtshock.playervaults.vaultmanagement.VaultManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class ResetCommand implements CommandExecutor {
    private final PlayerVaults plugin;
    private final Map<String, PendingReset> pendingResets = new HashMap<>();

    public ResetCommand(PlayerVaults plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Only console can execute this command
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("This command can only be executed from console.");
            return true;
        }

        if (args.length == 0) {
            sendUsage(sender, label);
            return true;
        }

        String action = args[0].toLowerCase();

        // Handle "all" command
        if (action.equals("all")) {
            if (args.length == 1) {
                // First step: ask for confirmation
                PendingReset pending = new PendingReset(ResetType.ALL, null);
                pendingResets.put("console", pending);

                sender.sendMessage("§c========================================");
                sender.sendMessage("§c WARNING: This will delete ALL vaults from ALL players!");
                sender.sendMessage("§c This action is IRREVERSIBLE!");
                sender.sendMessage("§c========================================");
                sender.sendMessage("§e To confirm, type: §f/" + label + " all confirm");
                sender.sendMessage("§e This confirmation will expire in 30 seconds.");
                sender.sendMessage("§c========================================");

                // Schedule confirmation expiration
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (pendingResets.containsKey("console")) {
                        pendingResets.remove("console");
                        sender.sendMessage("§e Reset confirmation expired.");
                    }
                }, 20L * 30); // 30 seconds

                return true;
            } else if (args.length == 2 && args[1].equalsIgnoreCase("confirm")) {
                // Second step: execute the reset
                PendingReset pending = pendingResets.get("console");

                if (pending == null || pending.type != ResetType.ALL) {
                    sender.sendMessage("§c No pending reset to confirm. Use /" + label + " all first.");
                    return true;
                }

                pendingResets.remove("console");
                resetAllVaults(sender);
                return true;
            }
        }

        // Handle single player reset
        if (args.length >= 1) {
            String playerName = args[0];

            if (args.length == 1) {
                // First step: ask for confirmation
                OfflinePlayer player = Bukkit.getOfflinePlayer(playerName);
                String targetUUID;

                if (player != null && player.hasPlayedBefore()) {
                    targetUUID = player.getUniqueId().toString();
                } else {
                    // Try to parse as UUID
                    try {
                        UUID.fromString(playerName);
                        targetUUID = playerName;
                    } catch (IllegalArgumentException e) {
                        sender.sendMessage("§c Player '" + playerName + "' not found and is not a valid UUID.");
                        return true;
                    }
                }

                PendingReset pending = new PendingReset(ResetType.PLAYER, targetUUID);
                pendingResets.put("console", pending);

                sender.sendMessage("§c========================================");
                sender.sendMessage("§c WARNING: This will delete ALL vaults for player: §f" + playerName);
                sender.sendMessage("§c UUID: §f" + targetUUID);
                sender.sendMessage("§c This action is IRREVERSIBLE!");
                sender.sendMessage("§c========================================");
                sender.sendMessage("§e To confirm, type: §f/" + label + " " + playerName + " confirm");
                sender.sendMessage("§e This confirmation will expire in 30 seconds.");
                sender.sendMessage("§c========================================");

                // Schedule confirmation expiration
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (pendingResets.containsKey("console")) {
                        pendingResets.remove("console");
                        sender.sendMessage("§e Reset confirmation expired.");
                    }
                }, 20L * 30); // 30 seconds

                return true;
            } else if (args.length == 2 && args[1].equalsIgnoreCase("confirm")) {
                // Second step: execute the reset
                PendingReset pending = pendingResets.get("console");

                if (pending == null || pending.type != ResetType.PLAYER) {
                    sender.sendMessage("§c No pending reset to confirm. Use /" + label + " <player> first.");
                    return true;
                }

                pendingResets.remove("console");
                resetPlayerVaults(sender, pending.target, playerName);
                return true;
            }
        }

        sendUsage(sender, label);
        return true;
    }

    private void resetAllVaults(CommandSender sender) {
        sender.sendMessage("§e Starting reset of ALL player vaults...");

        long startTime = System.currentTimeMillis();
        int deletedPlayers = 0;

        try {
            // Check storage type
            if (plugin.getConf().getStorage().getStorageType().equalsIgnoreCase("mysql") &&
                    DatabaseManager.getInstance() != null && DatabaseManager.getInstance().isEnabled()) {

                // MySQL storage
                sender.sendMessage("§e Deleting vaults from MySQL database...");
                Set<String> allUUIDs = DatabaseManager.getInstance().getAllPlayerUUIDs();

                for (String uuid : allUUIDs) {
                    DatabaseManager.getInstance().deleteAllVaults(uuid);
                    deletedPlayers++;

                    // Invalidate Redis cache if enabled
                    if (RedisManager.getInstance() != null && RedisManager.getInstance().isEnabled()) {
                        RedisManager.getInstance().invalidateAllCache(uuid);
                    }
                }

                sender.sendMessage("§a Deleted vaults for " + deletedPlayers + " players from MySQL.");

            } else {
                // File storage
                sender.sendMessage("§e Deleting vault files...");
                File vaultDir = plugin.getVaultData();

                if (vaultDir.exists() && vaultDir.isDirectory()) {
                    File[] files = vaultDir.listFiles((dir, name) -> name.endsWith(".yml"));

                    if (files != null) {
                        for (File file : files) {
                            if (file.delete()) {
                                deletedPlayers++;
                            } else {
                                sender.sendMessage("§c Failed to delete: " + file.getName());
                            }
                        }
                    }
                }

                // Clear the cached vault files
                VaultManager.getInstance().clearAllCache();

                sender.sendMessage("§a Deleted " + deletedPlayers + " vault files.");
            }

            long duration = System.currentTimeMillis() - startTime;
            sender.sendMessage("§a========================================");
            sender.sendMessage("§a Reset completed successfully!");
            sender.sendMessage("§a Total players affected: " + deletedPlayers);
            sender.sendMessage("§a Time taken: " + duration + "ms");
            sender.sendMessage("§a========================================");

            plugin.getLogger().warning("CONSOLE executed vault reset ALL - " + deletedPlayers + " players affected");

        } catch (Exception e) {
            sender.sendMessage("§c An error occurred during reset: " + e.getMessage());
            plugin.getLogger().severe("Error during vault reset: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void resetPlayerVaults(CommandSender sender, String uuid, String playerName) {
        sender.sendMessage("§e Resetting vaults for player: " + playerName + " (" + uuid + ")");

        try {
            VaultManager.getInstance().deleteAllVaults(uuid);

            sender.sendMessage("§a========================================");
            sender.sendMessage("§a Successfully deleted all vaults for: " + playerName);
            sender.sendMessage("§a UUID: " + uuid);
            sender.sendMessage("§a========================================");

            plugin.getLogger().warning("CONSOLE executed vault reset for player: " + playerName + " (" + uuid + ")");

        } catch (Exception e) {
            sender.sendMessage("§c An error occurred during reset: " + e.getMessage());
            plugin.getLogger().severe("Error during vault reset for " + uuid + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage("§e========================================");
        sender.sendMessage("§e PlayerVaultsX Reset Command");
        sender.sendMessage("§e This command can only be used from console!");
        sender.sendMessage("§e========================================");
        sender.sendMessage("§f /" + label + " <player> §7- Reset all vaults for a specific player");
        sender.sendMessage("§f /" + label + " all §7- Reset ALL vaults from ALL players");
        sender.sendMessage("§e========================================");
        sender.sendMessage("§c WARNING: All actions require confirmation and are IRREVERSIBLE!");
        sender.sendMessage("§e========================================");
    }

    private enum ResetType {
        ALL,
        PLAYER
    }

    private static class PendingReset {
        final ResetType type;
        final String target; // UUID for player reset, null for all

        PendingReset(ResetType type, String target) {
            this.type = type;
            this.target = target;
        }
    }
}
