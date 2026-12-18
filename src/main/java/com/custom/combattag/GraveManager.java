package com.custom.combattag;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Skull;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

public class GraveManager implements Listener {

    private final JavaPlugin plugin;
    private final Map<String, GraveData> graves = new HashMap<>();
    private File gravesFile;
    private YamlConfiguration gravesConfig;

    public static class GraveHolder implements InventoryHolder {
        private final String locKey;
        private Inventory inventory;

        public GraveHolder(String locKey) {
            this.locKey = locKey;
        }

        public String getLocKey() {
            return locKey;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }

        public void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }

    private static class GraveData {
        final UUID ownerUuid;
        final String ownerName;
        final Location location;
        final Inventory inventory;

        GraveData(UUID ownerUuid, String ownerName, Location location, Inventory inventory) {
            this.ownerUuid = ownerUuid;
            this.ownerName = ownerName;
            this.location = location;
            this.inventory = inventory;
        }
    }

    public GraveManager(JavaPlugin plugin) {
        this.plugin = plugin;
        loadGraves();
    }

    public void createGrave(Player victim, List<ItemStack> drops) {
        Location base = victim.getLocation().getBlock().getLocation();
        Block targetBlock = findValidGraveBlock(base);
        World world = targetBlock.getWorld();

        targetBlock.setType(Material.PLAYER_HEAD, false);
        if (targetBlock.getState() instanceof Skull skull) {
            skull.setOwningPlayer(victim);
            skull.update(true, false);
        }

        String key = toKey(targetBlock.getLocation());
        GraveHolder holder = new GraveHolder(key);
        Inventory inv = Bukkit.createInventory(holder, 54, Component.text(victim.getName() + "'s Grave"));
        holder.setInventory(inv);

        int max = Math.min(drops.size(), 54);
        IntStream.range(0, max).forEach(i -> inv.setItem(i, drops.get(i)));

        if (drops.size() != max) {
            IntStream.range(max, drops.size()).forEach(i -> world.dropItemNaturally(targetBlock.getLocation().add(0.5, 0.5, 0.5), drops.get(i)));
        }

        graves.put(key, new GraveData(victim.getUniqueId(), victim.getName(), targetBlock.getLocation(), inv));
        saveGraves();
    }
    private Block findValidGraveBlock(Location start) {
        World world = start.getWorld();
        int x = start.getBlockX();
        int y = Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, start.getBlockY()));
        int z = start.getBlockZ();

        Block at = world.getBlockAt(x, y, z);
        if (at.getType().isAir() || at.isReplaceable()) return at;

        Block below = at.getRelative(BlockFace.DOWN);
        if (below.getType().isAir() || below.isReplaceable()) return below;

        Block above = at.getRelative(BlockFace.UP);
        if (above.getType().isAir() || above.isReplaceable()) return above;

        return at;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onGraveInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null) return;

        String key = toKey(clicked.getLocation());
        GraveData grave = graves.get(key);
        if (grave == null) return;

        event.setCancelled(true);
        Player player = event.getPlayer();
        Location soundLoc = clicked.getLocation().add(0.5, 0.5, 0.5);

        if (player.isSneaking()) {
            boolean tookAny = false;
            for (int slot = 0; slot != 54; slot++) {
                ItemStack item = grave.inventory.getItem(slot);
                if (item == null || item.getType().isAir()) continue;

                Map<Integer, ItemStack> leftover = player.getInventory().addItem(item.clone());
                if (leftover.isEmpty()) {
                    grave.inventory.setItem(slot, null);
                    tookAny = true;
                } else {
                    ItemStack remaining = leftover.values().iterator().next();
                    if (remaining.getAmount() != item.getAmount()) {
                        grave.inventory.setItem(slot, remaining);
                        tookAny = true;
                    }
                    break;
                }
            }

            if (tookAny) {
                soundLoc.getWorld().playSound(soundLoc, Sound.BLOCK_CHEST_OPEN, SoundCategory.BLOCKS, 0.5f, 1.0f);
            }

            if (isGraveEmpty(grave.inventory)) {
                destroyGrave(key, false);
            } else {
                saveGraves();
            }
            return;
        }

        soundLoc.getWorld().playSound(soundLoc, Sound.BLOCK_CHEST_OPEN, SoundCategory.BLOCKS, 0.5f, 1.0f);
        player.openInventory(grave.inventory);
    }

    @EventHandler
    public void onGraveInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof GraveHolder holder)) return;
        Bukkit.getScheduler().runTask(plugin, () -> checkEmptyAndSave(holder.getLocKey()));
    }

    @EventHandler
    public void onGraveInventoryDrag(InventoryDragEvent event) {
        if (!(event.getInventory().getHolder() instanceof GraveHolder holder)) return;
        Bukkit.getScheduler().runTask(plugin, () -> checkEmptyAndSave(holder.getLocKey()));
    }

    @EventHandler
    public void onGraveInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof GraveHolder holder)) return;
        checkEmptyAndSave(holder.getLocKey());
    }

    private void checkEmptyAndSave(String key) {
        GraveData grave = graves.get(key);
        if (grave == null) return;
        if (isGraveEmpty(grave.inventory)) {
            destroyGrave(key, false);
        } else {
            saveGraves();
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGraveBreak(BlockBreakEvent event) {
        String key = toKey(event.getBlock().getLocation());
        if (!graves.containsKey(key)) return;

        event.setDropItems(false);
        destroyGrave(key, true);
    }

    @EventHandler
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(b -> graves.containsKey(toKey(b.getLocation())));
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(b -> graves.containsKey(toKey(b.getLocation())));
    }

    private boolean isGraveEmpty(Inventory inv) {
        for (ItemStack item : inv.getContents()) {
            if (item != null && !item.getType().isAir()) return false;
        }
        return true;
    }

    private void destroyGrave(String key, boolean dropItems) {
        GraveData grave = graves.remove(key);
        if (grave == null) return;

        Location loc = grave.location;
        World world = loc.getWorld();
        if (world != null) {
            Location center = loc.clone().add(0.5, 0.5, 0.5);
            if (dropItems) {
                for (ItemStack item : grave.inventory.getContents()) {
                    if (item != null && !item.getType().isAir()) {
                        world.dropItemNaturally(center, item);
                    }
                }
            }
            new ArrayList<>(grave.inventory.getViewers()).forEach(viewer -> viewer.closeInventory());

            loc.getBlock().setType(Material.AIR, false);
            world.playSound(center, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1.0f, 0.8f);
        }
        saveGraves();
    }

    private String toKey(Location loc) {
        return loc.getWorld().getName() + ";" + loc.getBlockX() + ";" + loc.getBlockY() + ";" + loc.getBlockZ();
    }

    public void saveGraves() {
        if (gravesFile == null) gravesFile = new File(plugin.getDataFolder(), "graves.yml");
        gravesConfig = new YamlConfiguration();
        for (Map.Entry<String, GraveData> entry : graves.entrySet()) {
            String path = "graves." + entry.getKey();
            GraveData g = entry.getValue();
            gravesConfig.set(path + ".ownerUuid", g.ownerUuid.toString());
            gravesConfig.set(path + ".ownerName", g.ownerName);
            gravesConfig.set(path + ".items", g.inventory.getContents());
        }
        try {
            gravesConfig.save(gravesFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save graves: " + e.getMessage());
        }
    }

    private void loadGraves() {
        gravesFile = new File(plugin.getDataFolder(), "graves.yml");
        if (!gravesFile.exists()) return;
        gravesConfig = YamlConfiguration.loadConfiguration(gravesFile);
        if (gravesConfig.getConfigurationSection("graves") == null) return;

        for (String key : gravesConfig.getConfigurationSection("graves").getKeys(false)) {
            try {
                List<String> parts = Arrays.asList(key.split(";"));
                World world = Bukkit.getWorld(parts.get(0));
                if (world == null) continue;

                Location loc = new Location(world, Integer.parseInt(parts.get(1)), Integer.parseInt(parts.get(2)), Integer.parseInt(parts.get(3)));
                UUID ownerUuid = UUID.fromString(gravesConfig.getString("graves." + key + ".ownerUuid"));
                String ownerName = gravesConfig.getString("graves." + key + ".ownerName", "Player");

                GraveHolder holder = new GraveHolder(key);
                Inventory inv = Bukkit.createInventory(holder, 54, Component.text(ownerName + "'s Grave"));
                holder.setInventory(inv);

                List<?> rawList = gravesConfig.getList("graves." + key + ".items");
                if (rawList != null) {
                    IntStream.range(0, Math.min(rawList.size(), 54)).forEach(i -> {
                        if (rawList.get(i) instanceof ItemStack stack) {
                            inv.setItem(i, stack);
                        }
                    });
                }

                Block b = loc.getBlock();
                if (b.getType() != Material.PLAYER_HEAD) {
                    b.setType(Material.PLAYER_HEAD, false);
                    if (b.getState() instanceof Skull skull) {
                        OfflinePlayer off = Bukkit.getOfflinePlayer(ownerUuid);
                        skull.setOwningPlayer(off);
                        skull.update(true, false);
                    }
                }

                graves.put(key, new GraveData(ownerUuid, ownerName, loc, inv));
            } catch (Exception ignored) {
            }
        }
    }
}
