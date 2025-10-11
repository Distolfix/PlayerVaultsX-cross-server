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

package com.drtshock.playervaults.converters;

import com.drtshock.playervaults.PlayerVaults;
import com.drtshock.playervaults.vaultmanagement.DatabaseManager;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

/**
 * Converter to migrate vault data from YAML files to MySQL database
 */
public class MySQLConverter implements Converter {
    private final PlayerVaults plugin;

    public MySQLConverter(PlayerVaults plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean canConvert() {
        // Check if MySQL is enabled and there are YAML files to convert
        if (DatabaseManager.getInstance() == null || !DatabaseManager.getInstance().isEnabled()) {
            return false;
        }

        File vaultDir = plugin.getVaultData();
        if (!vaultDir.exists() || !vaultDir.isDirectory()) {
            return false;
        }

        File[] vaultFiles = vaultDir.listFiles((dir, name) -> name.endsWith(".yml"));
        return vaultFiles != null && vaultFiles.length > 0;
    }

    @Override
    public int run(org.bukkit.command.CommandSender initiator) {
        if (DatabaseManager.getInstance() == null || !DatabaseManager.getInstance().isEnabled()) {
            plugin.getLogger().severe("Cannot run MySQL converter: MySQL is not enabled!");
            return 0;
        }

        File vaultDir = plugin.getVaultData();
        if (!vaultDir.exists() || !vaultDir.isDirectory()) {
            plugin.getLogger().warning("No vault directory found to convert!");
            return 0;
        }

        File[] vaultFiles = vaultDir.listFiles((dir, name) -> name.endsWith(".yml"));
        if (vaultFiles == null || vaultFiles.length == 0) {
            plugin.getLogger().info("No vault files found to convert.");
            return 0;
        }

        plugin.getLogger().info("Starting conversion of " + vaultFiles.length + " vault files to MySQL...");

        AtomicInteger totalVaults = new AtomicInteger(0);
        AtomicInteger playerCount = new AtomicInteger(0);

        for (File vaultFile : vaultFiles) {
            try {
                String uuid = vaultFile.getName().replace(".yml", "");
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(vaultFile);

                Set<String> keys = yaml.getKeys(false);
                if (keys.isEmpty()) {
                    continue;
                }

                int vaultsConverted = 0;
                for (String key : keys) {
                    try {
                        // Parse vault number from key (format: vault1, vault2, etc.)
                        if (!key.startsWith("vault")) {
                            continue;
                        }

                        int vaultNumber = Integer.parseInt(key.substring(5));
                        String data = yaml.getString(key);

                        if (data != null && !data.isEmpty()) {
                            DatabaseManager.getInstance().saveVault(uuid, vaultNumber, data);
                            vaultsConverted++;
                            totalVaults.incrementAndGet();
                        }
                    } catch (NumberFormatException e) {
                        plugin.getLogger().warning("Invalid vault key format: " + key + " in file " + vaultFile.getName());
                    } catch (Exception e) {
                        plugin.getLogger().log(Level.WARNING, "Failed to convert vault " + key + " for " + uuid, e);
                    }
                }

                if (vaultsConverted > 0) {
                    playerCount.incrementAndGet();
                    PlayerVaults.debug("Converted " + vaultsConverted + " vaults for " + uuid);
                }

            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "Failed to convert file: " + vaultFile.getName(), e);
            }
        }

        plugin.getLogger().info("Conversion complete! Converted " + totalVaults.get() +
                               " vaults from " + playerCount.get() + " players to MySQL.");

        return playerCount.get();
    }

    @Override
    public String getName() {
        return "MySQL Migration";
    }
}
