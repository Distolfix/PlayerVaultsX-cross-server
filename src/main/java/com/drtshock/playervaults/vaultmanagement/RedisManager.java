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
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.JedisPubSub;

import java.util.logging.Level;

public class RedisManager {
    private static RedisManager instance;
    private JedisPool jedisPool;
    private final PlayerVaults plugin;
    private boolean enabled = false;
    private VaultUpdateListener vaultUpdateListener;
    private Thread listenerThread;

    private static final String VAULT_UPDATE_CHANNEL = "playervaults:update";
    private static final String VAULT_PREFIX = "pv:vault:";

    public RedisManager(PlayerVaults plugin) {
        this.plugin = plugin;
        instance = this;
    }

    public static RedisManager getInstance() {
        return instance;
    }

    public boolean connect() {
        Config.Storage.Redis redisConfig = plugin.getConf().getStorage().getRedis();

        if (!redisConfig.isEnabled()) {
            plugin.getLogger().info("Redis is disabled.");
            return false;
        }

        try {
            JedisPoolConfig poolConfig = new JedisPoolConfig();
            poolConfig.setMaxTotal(redisConfig.getMaxConnections());
            poolConfig.setMaxIdle(redisConfig.getMaxConnections() / 2);
            poolConfig.setMinIdle(5);
            poolConfig.setTestOnBorrow(true);
            poolConfig.setTestOnReturn(true);
            poolConfig.setTestWhileIdle(true);

            if (redisConfig.getPassword() == null || redisConfig.getPassword().isEmpty()) {
                this.jedisPool = new JedisPool(poolConfig, redisConfig.getHost(),
                        redisConfig.getPort(), redisConfig.getTimeout());
            } else {
                this.jedisPool = new JedisPool(poolConfig, redisConfig.getHost(),
                        redisConfig.getPort(), redisConfig.getTimeout(), redisConfig.getPassword());
            }

            // Test connection
            try (Jedis jedis = jedisPool.getResource()) {
                jedis.select(redisConfig.getDatabase());
                jedis.ping();
            }

            this.enabled = true;
            plugin.getLogger().info("Successfully connected to Redis!");

            // Start pub/sub listener
            startPubSubListener();

            return true;
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to Redis!", e);
            this.enabled = false;
            return false;
        }
    }

    private void startPubSubListener() {
        vaultUpdateListener = new VaultUpdateListener();
        listenerThread = new Thread(() -> {
            try (Jedis jedis = jedisPool.getResource()) {
                jedis.select(plugin.getConf().getStorage().getRedis().getDatabase());
                jedis.subscribe(vaultUpdateListener, VAULT_UPDATE_CHANNEL);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Redis Pub/Sub listener disconnected", e);
            }
        }, "PlayerVaults-Redis-PubSub");
        listenerThread.start();
        plugin.getLogger().info("Started Redis Pub/Sub listener for vault synchronization");
    }

    public void cacheVault(String uuid, int vaultNumber, String data) {
        if (!enabled) return;

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.select(plugin.getConf().getStorage().getRedis().getDatabase());
            String key = VAULT_PREFIX + uuid + ":" + vaultNumber;

            int expiration = plugin.getConf().getStorage().getRedis().getCacheExpiration();
            if (expiration > 0) {
                jedis.setex(key, expiration, data);
            } else {
                jedis.set(key, data);
            }

            PlayerVaults.debug("Cached vault " + vaultNumber + " for " + uuid + " in Redis");
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to cache vault in Redis", e);
        }
    }

    public String getCachedVault(String uuid, int vaultNumber) {
        if (!enabled) return null;

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.select(plugin.getConf().getStorage().getRedis().getDatabase());
            String key = VAULT_PREFIX + uuid + ":" + vaultNumber;
            String data = jedis.get(key);

            if (data != null) {
                PlayerVaults.debug("Retrieved cached vault " + vaultNumber + " for " + uuid + " from Redis");
            }

            return data;
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to get cached vault from Redis", e);
            return null;
        }
    }

    public void invalidateCache(String uuid, int vaultNumber) {
        if (!enabled) return;

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.select(plugin.getConf().getStorage().getRedis().getDatabase());
            String key = VAULT_PREFIX + uuid + ":" + vaultNumber;
            jedis.del(key);
            PlayerVaults.debug("Invalidated cache for vault " + vaultNumber + " of " + uuid);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to invalidate vault cache", e);
        }
    }

    public void invalidateAllCache(String uuid) {
        if (!enabled) return;

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.select(plugin.getConf().getStorage().getRedis().getDatabase());
            String pattern = VAULT_PREFIX + uuid + ":*";

            for (String key : jedis.keys(pattern)) {
                jedis.del(key);
            }

            PlayerVaults.debug("Invalidated all cache for " + uuid);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to invalidate all vault cache", e);
        }
    }

    public void publishVaultUpdate(String uuid, int vaultNumber) {
        if (!enabled) return;

        try (Jedis jedis = jedisPool.getResource()) {
            jedis.select(plugin.getConf().getStorage().getRedis().getDatabase());
            String message = uuid + ":" + vaultNumber;
            jedis.publish(VAULT_UPDATE_CHANNEL, message);
            PlayerVaults.debug("Published vault update for " + uuid + " vault " + vaultNumber);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to publish vault update", e);
        }
    }

    private class VaultUpdateListener extends JedisPubSub {
        @Override
        public void onMessage(String channel, String message) {
            if (!channel.equals(VAULT_UPDATE_CHANNEL)) return;

            try {
                String[] parts = message.split(":");
                if (parts.length != 2) return;

                String uuid = parts[0];
                int vaultNumber = Integer.parseInt(parts[1]);

                PlayerVaults.debug("Received vault update notification for " + uuid + " vault " + vaultNumber);

                // Invalidate cache on this server
                invalidateCache(uuid, vaultNumber);

                // Close the vault if it's open on this server
                Bukkit.getScheduler().runTask(plugin, () -> {
                    VaultViewInfo info = new VaultViewInfo(uuid, vaultNumber);

                    // Check if this vault is currently open
                    if (plugin.getOpenInventories().containsKey(info.toString())) {
                        // Find the player viewing this vault
                        for (Player player : Bukkit.getOnlinePlayers()) {
                            if (plugin.getInVault().containsKey(player.getUniqueId().toString())) {
                                VaultViewInfo playerInfo = plugin.getInVault().get(player.getUniqueId().toString());
                                if (playerInfo.toString().equals(info.toString())) {
                                    // Close the vault for this player
                                    player.closeInventory();
                                    plugin.getTL().vaultUpdated().send(player);
                                    PlayerVaults.debug("Closed vault for " + player.getName() + " due to update from another server");
                                    break;
                                }
                            }
                        }

                        // Remove from open inventories
                        plugin.getOpenInventories().remove(info.toString());
                    }
                });
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Error processing vault update message", e);
            }
        }

        @Override
        public void onSubscribe(String channel, int subscribedChannels) {
            PlayerVaults.debug("Subscribed to Redis channel: " + channel);
        }

        @Override
        public void onUnsubscribe(String channel, int subscribedChannels) {
            PlayerVaults.debug("Unsubscribed from Redis channel: " + channel);
        }
    }

    public void close() {
        if (vaultUpdateListener != null && vaultUpdateListener.isSubscribed()) {
            vaultUpdateListener.unsubscribe();
        }

        if (listenerThread != null && listenerThread.isAlive()) {
            listenerThread.interrupt();
        }

        if (jedisPool != null && !jedisPool.isClosed()) {
            jedisPool.close();
            plugin.getLogger().info("Closed Redis connection pool.");
        }
    }

    public boolean isEnabled() {
        return enabled;
    }
}
