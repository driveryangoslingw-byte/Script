package musicundfilm.gamblercraft;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

public final class GamblerCraft implements ModInitializer {
    public static final String MOD_ID = "gamblercraft";
    public static final Item LUCKY_DICE = new LuckyDice(new Item.Settings().maxCount(16));

    @Override
    public void onInitialize() {
        Registry.register(Registries.ITEM, new Identifier(MOD_ID, "lucky_dice"), LUCKY_DICE);
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(entries -> entries.add(LUCKY_DICE));
    }

    private static final class LuckyDice extends Item {
        LuckyDice(Settings settings) { super(settings); }

        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity player, Hand hand) {
            ItemStack stack = player.getStackInHand(hand);
            if (world.isClient) return TypedActionResult.success(stack, true);
            if (player.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);
            player.getItemCooldownManager().set(this, 40);
            if (!player.getAbilities().creativeMode) stack.decrement(1);
            int roll = world.random.nextInt(100);
            String outcome;
            if (roll < 5) {
                give(player, new ItemStack(Items.DIAMOND, 3));
                outcome = "jackpot";
            } else if (roll < 20) {
                give(player, new ItemStack(Items.EMERALD, 3));
                outcome = "emeralds";
            } else if (roll < 40) {
                give(player, new ItemStack(Items.GOLD_INGOT, 4));
                outcome = "gold";
            } else if (roll < 60) {
                give(player, new ItemStack(Items.BREAD, 6));
                outcome = "food";
            } else if (roll < 80) {
                player.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 600, 1));
                outcome = "speed";
            } else {
                player.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 200, 0));
                outcome = "slowness";
            }
            player.sendMessage(Text.translatable("message.gamblercraft." + outcome), true);
            world.playSound(null, player.getBlockPos(), SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.8F, roll < 5 ? 1.6F : 1.0F);
            if (world instanceof ServerWorld server) {
                server.spawnParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1, player.getZ(), 16, 0.4, 0.5, 0.4, 0.05);
            }
            return TypedActionResult.success(stack, false);
        }

        private static void give(PlayerEntity player, ItemStack reward) {
            player.getInventory().insertStack(reward);
            if (!reward.isEmpty()) player.dropItem(reward, false);
        }
    }
}
