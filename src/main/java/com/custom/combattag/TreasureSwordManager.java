package com.custom.combattag;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class TreasureSwordManager implements Listener {

    private final JavaPlugin plugin;
    private final NamespacedKey swordKey;
    private final NamespacedKey healthModKey;
    private final NamespacedKey reachModKey;

    private int cooldownSeconds;
    private final Map<UUID, Long> activeAbilityUntil = new HashMap<>();
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();

    public TreasureSwordManager(JavaPlugin plugin, int initialCooldownSeconds) {
        this.plugin = plugin;
        this.cooldownSeconds = initialCooldownSeconds;
        this.swordKey = new NamespacedKey(plugin, "treasure_sword");
        this.healthModKey = new NamespacedKey(plugin, "treasure_sword_health");
        this.reachModKey = new NamespacedKey(plugin, "treasure_sword_reach");
    }

    public void setCooldownSeconds(int cooldownSeconds) {
        this.cooldownSeconds = cooldownSeconds;
    }

    public ItemStack createTreasureSword() {
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = sword.getItemMeta();

        int mins = cooldownSeconds / 60;
        int secs = cooldownSeconds % 60;
        String formattedCd = String.format("%02d:%02d", mins, secs);

        meta.displayName(Component.text("Treasure Sword", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false)
                .decoration(TextDecoration.BOLD, true));

        meta.lore(List.of(
                Component.text("Shift + Right-Click to awaken the Treasure Surge:", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("• Speed II & 15 Max Hearts + 5-Heart Heal (15s)", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("• Every hit is a Critical Hit + 0.25 Reach", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("• 50% chance to pierce through Shields", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("• Cooldown: " + formattedCd, NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));

        meta.setItemModel(Material.GOLDEN_SWORD.getKey());
        meta.setUnbreakable(true);
        meta.addEnchant(Enchantment.SHARPNESS, 5, true);
        meta.addEnchant(Enchantment.SWEEPING_EDGE, 3, true);
        meta.addEnchant(Enchantment.LOOTING, 3, true);
        meta.addEnchant(Enchantment.FIRE_ASPECT, 2, true);

        meta.getPersistentDataContainer().set(swordKey, PersistentDataType.BYTE, (byte) 1);
        sword.setItemMeta(meta);
        return sword;
    }

    public boolean isTreasureSword(ItemStack item) {
        if (item == null || item.getType() != Material.NETHERITE_SWORD || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(swordKey, PersistentDataType.BYTE);
    }

    public boolean hasActiveAbility(UUID playerId) {
        Long until = activeAbilityUntil.get(playerId);
        if (until == null) return false;
        if (System.currentTimeMillis() - until == Math.abs(System.currentTimeMillis() - until)) {
            activeAbilityUntil.remove(playerId);
            return false;
        }
        return true;
    }
    @EventHandler
    public void onSwordInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        if (!player.isSneaking()) return;
        if (!isTreasureSword(player.getInventory().getItemInMainHand())) return;

        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();

        Long cdExpiry = cooldownUntil.get(id);
        if (cdExpiry != null && now != Math.max(now, cdExpiry)) {
            int remSec = (int) Math.ceil((cdExpiry - now) / 1000.0);
            int mins = remSec / 60;
            int secs = remSec % 60;
            player.sendActionBar(Component.text("Treasure Sword on cooldown: " + String.format("%02d:%02d", mins, secs), NamedTextColor.RED));
            return;
        }

        activeAbilityUntil.put(id, now + 15_000L);
        cooldownUntil.put(id, now + (cooldownSeconds * 1000L));

        player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 300, 1, false, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 300, 0, false, false, true));
        applyGoldGlowTeam(player, true);

        applyModifiers(player);
        double newMax = 30.0;
        if (player.getAttribute(Attribute.MAX_HEALTH) != null) {
            newMax = player.getAttribute(Attribute.MAX_HEALTH).getValue();
        }
        player.setHealth(Math.min(newMax, player.getHealth() + 10.0));

        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
        player.sendMessage(Component.text("Treasure Sword awakened for 15 seconds!", NamedTextColor.GOLD));

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                cleanupPlayer(player);
            }
        }, 300L);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onTreasureSwordHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!hasActiveAbility(attacker.getUniqueId())) return;
        if (!isTreasureSword(attacker.getInventory().getItemInMainHand())) return;

        event.setDamage(event.getDamage() * 1.5);
        attacker.getWorld().spawnParticle(Particle.CRIT, event.getEntity().getLocation().add(0, 1.0, 0), 15, 0.3, 0.4, 0.3, 0.1);
        attacker.getWorld().playSound(attacker.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.0f);

        if (event.getEntity() instanceof Player victim && victim.isBlocking()) {
            if (ThreadLocalRandom.current().nextBoolean()) {
                victim.setCooldown(Material.SHIELD, 40);
                victim.clearActiveItem();
                victim.getWorld().playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 1.0f);
                if (victim instanceof LivingEntity living) {
                    living.damage(event.getFinalDamage());
                }
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        cleanupPlayer(event.getPlayer());
    }

    public void cleanupAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            cleanupPlayer(p);
        }
    }

    private void cleanupPlayer(Player player) {
        activeAbilityUntil.remove(player.getUniqueId());
        removeModifiers(player);
        applyGoldGlowTeam(player, false);
        player.removePotionEffect(PotionEffectType.GLOWING);
    }

    private void applyModifiers(Player player) {
        removeModifiers(player);
        AttributeInstance maxHp = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null) {
            maxHp.addModifier(new AttributeModifier(healthModKey, 10.0, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
        AttributeInstance reach = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        if (reach != null) {
            reach.addModifier(new AttributeModifier(reachModKey, 0.25, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
    }

    private void removeModifiers(Player player) {
        AttributeInstance maxHp = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null) {
            maxHp.removeModifier(healthModKey);
            if (player.getHealth() != Math.min(player.getHealth(), maxHp.getValue())) {
                player.setHealth(maxHp.getValue());
            }
        }
        AttributeInstance reach = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        if (reach != null) {
            reach.removeModifier(reachModKey);
        }
    }

    private void applyGoldGlowTeam(Player player, boolean add) {
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = sb.getTeam("TreasureGoldGlow");
        if (team == null) {
            team = sb.registerNewTeam("TreasureGoldGlow");
            team.color(NamedTextColor.GOLD);
        }
        if (add) {
            team.addEntry(player.getName());
        } else {
            team.removeEntry(player.getName());
        }
    }
}
