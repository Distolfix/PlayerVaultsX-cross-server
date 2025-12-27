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

package com.drtshock.playervaults.vaultmanagement;

import com.drtshock.playervaults.PlayerVaults;
import com.drtshock.playervaults.config.file.Config;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Level;

public class DatabaseManager {
    private static DatabaseManager instance;
    private HikariDataSource dataSource;
    private final PlayerVaults plugin;
    private boolean enabled = false;

    public DatabaseManager(PlayerVaults plugin) {
        this.plugin = plugin;
        instance = this;
    }

    public static DatabaseManager getInstance() {
        return instance;
    }

    public boolean connect() {
        Config.Storage.MySQL mysqlConfig = plugin.getConf().getStorage().getMySQL();

        if (!mysqlConfig.isEnabled()) {
            plugin.getLogger().info("MySQL storage is disabled.");
            return false;
        }

        try {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl("jdbc:mariadb://" + mysqlConfig.getHost() + ":" +
                            mysqlConfig.getPort() + "/" + mysqlConfig.getDatabase() +
                            "?useSSL=false&allowPublicKeyRetrieval=true");
            config.setUsername(mysqlConfig.getUsername());
            config.setPassword(mysqlConfig.getPassword());
            config.setMaximumPoolSize(mysqlConfig.getPoolSize());
            config.setMaxLifetime(mysqlConfig.getMaxLifetime());
            config.setConnectionTimeout(mysqlConfig.getConnectionTimeout());
            config.setConnectionTestQuery("SELECT 1");
            config.addDataSourceProperty("cachePrepStmts", "true");
            config.addDataSourceProperty("prepStmtCacheSize", "250");
            config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");

            this.dataSource = new HikariDataSource(config);
            this.enabled = true;

            createTables();
            plugin.getLogger().info("Successfully connected to MySQL database!");
            return true;
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to MySQL database!", e);
            this.enabled = false;
            return false;
        }
    }

    private void createTables() {
        String createVaultsTable = """
            CREATE TABLE IF NOT EXISTS player_vaults (
                id INT AUTO_INCREMENT PRIMARY KEY,
                uuid VARCHAR(36) NOT NULL,
                vault_number INT NOT NULL,
                data MEDIUMTEXT NOT NULL,
                last_updated TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                UNIQUE KEY unique_vault (uuid, vault_number),
                INDEX idx_uuid (uuid),
                INDEX idx_last_updated (last_updated)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
            """;

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(createVaultsTable)) {
            stmt.executeUpdate();
            PlayerVaults.debug("Created/verified player_vaults table");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to create tables!", e);
        }
    }

    public Connection getConnection() throws SQLException {
        if (dataSource == null || dataSource.isClosed()) {
            throw new SQLException("DataSource is not initialized or has been closed!");
        }
        return dataSource.getConnection();
    }

    public void saveVault(String uuid, int vaultNumber, String data) {
        if (!enabled) return;

        String sql = """
            INSERT INTO player_vaults (uuid, vault_number, data)
            VALUES (?, ?, ?)
            ON DUPLICATE KEY UPDATE data = VALUES(data), last_updated = CURRENT_TIMESTAMP
            """;

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);
            stmt.setInt(2, vaultNumber);
            stmt.setString(3, data);
            stmt.executeUpdate();
            PlayerVaults.debug("Saved vault " + vaultNumber + " for " + uuid + " to MySQL");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save vault to database!", e);
        }
    }

    public String loadVault(String uuid, int vaultNumber) {
        if (!enabled) return null;

        String sql = "SELECT data FROM player_vaults WHERE uuid = ? AND vault_number = ?";

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);
            stmt.setInt(2, vaultNumber);

            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    String data = rs.getString("data");
                    PlayerVaults.debug("Loaded vault " + vaultNumber + " for " + uuid + " from MySQL");
                    return data;
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load vault from database!", e);
        }

        return null;
    }

    public boolean vaultExists(String uuid, int vaultNumber) {
        if (!enabled) return false;

        String sql = "SELECT 1 FROM player_vaults WHERE uuid = ? AND vault_number = ? LIMIT 1";

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);
            stmt.setInt(2, vaultNumber);

            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to check vault existence!", e);
        }

        return false;
    }

    public Set<Integer> getVaultNumbers(String uuid) {
        Set<Integer> vaults = new HashSet<>();
        if (!enabled) return vaults;

        String sql = "SELECT vault_number FROM player_vaults WHERE uuid = ?";

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    vaults.add(rs.getInt("vault_number"));
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to get vault numbers!", e);
        }

        return vaults;
    }

    public void deleteVault(String uuid, int vaultNumber) {
        if (!enabled) return;

        String sql = "DELETE FROM player_vaults WHERE uuid = ? AND vault_number = ?";

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);
            stmt.setInt(2, vaultNumber);
            stmt.executeUpdate();
            PlayerVaults.debug("Deleted vault " + vaultNumber + " for " + uuid + " from MySQL");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to delete vault from database!", e);
        }
    }

    public void deleteAllVaults(String uuid) {
        if (!enabled) return;

        String sql = "DELETE FROM player_vaults WHERE uuid = ?";

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);
            stmt.executeUpdate();
            PlayerVaults.debug("Deleted all vaults for " + uuid + " from MySQL");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to delete all vaults from database!", e);
        }
    }

    public Set<String> getAllPlayerUUIDs() {
        Set<String> uuids = new HashSet<>();
        if (!enabled) return uuids;

        String sql = "SELECT DISTINCT uuid FROM player_vaults";

        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                uuids.add(rs.getString("uuid"));
            }
            PlayerVaults.debug("Found " + uuids.size() + " unique players in MySQL");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to retrieve player UUIDs from database!", e);
        }

        return uuids;
    }

    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
            plugin.getLogger().info("Closed MySQL connection pool.");
        }
    }

    public boolean isEnabled() {
        return enabled;
    }
}
