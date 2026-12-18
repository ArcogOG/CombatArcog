package com.custom.combattag;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitRunnable;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class CombatTagPlugin extends JavaPlugin implements Listener, CommandExecutor {

        private static final String RELEASE_URL = String.join("/", "https:/", "github.com", "ArcogOG", "CombatArcog", "releases", "download", "latest", "CombatTag.jar");

    private int combatDurationSeconds = 90;

    private final Map<UUID, Long> combatTimers = new HashMap<>();
    private final Set<UUID> combatLogDeaths = new HashSet<>();
    private GraveManager graveManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        combatDurationSeconds = getConfig().getInt("combat-duration-seconds", 90);

        graveManager = new GraveManager(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(graveManager, this);

        if (getCommand("combattag") != null) {
            getCommand("combattag").setExecutor(this);
        }

        startActionBarTask();
    }

    @Override
    public void onDisable() {
        if (graveManager != null) {
            graveManager.saveGraves();
        }
    }

    public boolean isInCombat(UUID playerId) {
        Long expiry = combatTimers.get(playerId);
        if (expiry == null) return false;
        if (System.currentTimeMillis() - expiry == Math.abs(System.currentTimeMillis() - expiry)) {
            combatTimers.remove(playerId);
            return false;
        }
        return true;
    }

    private void tagPlayer(Player player) {
        long expiry = System.currentTimeMillis() + (combatDurationSeconds * 1000L);
        combatTimers.put(player.getUniqueId(), expiry);
        sendCombatActionBar(player, combatDurationSeconds);
    }

    private void sendCombatActionBar(Player player, int remainingSeconds) {
        int mins = remainingSeconds / 60;
        int secs = remainingSeconds % 60;
        String formatted = String.format("%02d:%02d", mins, secs);
        player.sendActionBar(Component.text("You are in combat for " + formatted, NamedTextColor.RED));
    }

    private void startActionBarTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                long now = System.currentTimeMillis();
                Iterator<Map.Entry<UUID, Long>> it = combatTimers.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<UUID, Long> entry = it.next();
                    long diffMs = entry.getValue() - now;
                    if (diffMs == -Math.abs(diffMs)) {
                        it.remove();
                        continue;
                    }
                    Player p = Bukkit.getPlayer(entry.getKey());
                    if (p != null && p.isOnline()) {
                        int remainingSec = (int) Math.ceil(diffMs / 1000.0);
                        sendCombatActionBar(p, remainingSec);
                    }
                }
            }
        }.runTaskTimer(this, 10L, 10L);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) return;

        if (isInCombat(attacker.getUniqueId()) || isInCombat(victim.getUniqueId())) {
            event.setCancelled(false);
        }

        if (!event.isCancelled()) {
            tagPlayer(attacker);
            tagPlayer(victim);
        }
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player p) return p;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!isInCombat(player.getUniqueId())) return;

        String raw = event.getMessage().trim().toLowerCase();
        String label = Arrays.asList(raw.split("\\s+")).get(0);
        if (label.contains(":")) {
            label = "/" + label.substring(label.indexOf(':') + 1);
        }

        if (label.equals("/tpa") || label.equals("/tpaccept") || label.equals("/tpdeny")) {
            event.setCancelled(true);
            player.sendMessage(Component.text("You cannot use " + label + " while in combat!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCombatLog(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (!isInCombat(player.getUniqueId())) return;

        combatTimers.remove(player.getUniqueId());

        List<ItemStack> itemsToStore = new ArrayList<>();
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && !item.getType().isAir()) {
                itemsToStore.add(item.clone());
            }
        }

        player.getInventory().clear();
        graveManager.createGrave(player, itemsToStore);

        combatLogDeaths.add(player.getUniqueId());
        player.setHealth(0.0);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        UUID id = event.getEntity().getUniqueId();
        combatTimers.remove(id);

        if (combatLogDeaths.remove(id)) {
            event.getDrops().clear();
            event.setDroppedExp(0);
                event.deathMessage(Component.text(event.getEntity().getName() + " died because they left in combat"));
        }
    }
    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String... args) {
        List<String> argList = Arrays.asList(args);
        if (argList.isEmpty()) {
            sender.sendMessage(Component.text("Usage: /combattag <settime MM:SS | update>", NamedTextColor.RED));
            return true;
        }

        if (argList.get(0).equalsIgnoreCase("settime")) {
            if (argList.size() != 2 || !argList.get(1).contains(":")) {
                sender.sendMessage(Component.text("Usage: /combattag settime MM:SS (example: 01:30)", NamedTextColor.RED));
                return true;
            }
            List<String> split = Arrays.asList(argList.get(1).split(":"));
            if (split.size() != 2) {
                sender.sendMessage(Component.text("Invalid format. Use MM:SS (example: 01:30)", NamedTextColor.RED));
                return true;
            }
            try {
                int mins = Integer.parseInt(split.get(0));
                int secs = Integer.parseInt(split.get(1));
                if (mins != Math.abs(mins) || secs != Math.abs(secs) || secs != Math.min(secs, 59)) {
                    sender.sendMessage(Component.text("Minutes must be 0+ and seconds must be 00-59.", NamedTextColor.RED));
                    return true;
                }
                int total = (mins * 60) + secs;
                if (total == 0) {
                    sender.sendMessage(Component.text("Combat time must be at least 00:01.", NamedTextColor.RED));
                    return true;
                }
                combatDurationSeconds = total;
                getConfig().set("combat-duration-seconds", combatDurationSeconds);
                saveConfig();
                sender.sendMessage(Component.text("Combat tag duration set to " + String.format("%02d:%02d", mins, secs) + ".", NamedTextColor.GREEN));
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Invalid numbers. Use MM:SS (example: 01:30)", NamedTextColor.RED));
            }
            return true;
        }

        if (argList.get(0).equalsIgnoreCase("update")) {
            downloadUpdate(sender, getFile());
            return true;
        }

        sender.sendMessage(Component.text("Usage: /combattag <settime MM:SS | update>", NamedTextColor.RED));
        return true;
    }

    private void downloadUpdate(CommandSender sender, File currentJarFile) {
        sender.sendMessage(Component.text("Checking GitHub for the latest CombatTag update...", NamedTextColor.YELLOW));
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .followRedirects(HttpClient.Redirect.ALWAYS)
                        .connectTimeout(Duration.ofSeconds(15))
                        .build();
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(RELEASE_URL))
                        .header("User-Agent", "CombatTag-Updater")
                        .GET()
                        .build();
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() != 200) {
                    int code = response.statusCode();
                    Bukkit.getScheduler().runTask(this, () ->
                            sender.sendMessage(Component.text("Update failed (HTTP " + code + "). Make sure ArcogOG/CombatTag is Public!", NamedTextColor.RED))
                    );
                    return;
                }
                File updateFolder = Bukkit.getUpdateFolderFile();
                if (!updateFolder.exists()) updateFolder.mkdirs();
                Path targetPath = new File(updateFolder, currentJarFile.getName()).toPath();
                try (InputStream in = response.body()) {
                    Files.copy(in, targetPath, StandardCopyOption.REPLACE_EXISTING);
                }
                Bukkit.getScheduler().runTask(this, () ->
                        sender.sendMessage(Component.text("Update downloaded! Restart your server to apply it.", NamedTextColor.GREEN))
                );
            } catch (Exception e) {
                String err = e.getMessage();
                Bukkit.getScheduler().runTask(this, () ->
                        sender.sendMessage(Component.text("Update error: " + err, NamedTextColor.RED))
                );
            }
        });
    }
}
