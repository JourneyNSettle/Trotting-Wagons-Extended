package net.favouriteless.trotting_wagons.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.favouriteless.trotting_wagons.TrottingWagons;
import net.favouriteless.trotting_wagons.common.entities.BaseWagon;
import net.favouriteless.trotting_wagons.common.entities.Chassis;
import net.favouriteless.trotting_wagons.common.entities.WagonBuild;
import net.favouriteless.trotting_wagons.common.entities.base.AbstractWagon;
import net.favouriteless.trotting_wagons.common.items.HorseWhipItem;
import net.favouriteless.trotting_wagons.common.items.WheelItem;
import net.favouriteless.trotting_wagons.common.network.packets.HitchAnimalPayload;
import net.favouriteless.trotting_wagons.common.network.packets.OpenWagonMenuPayload;
import net.favouriteless.trotting_wagons.common.network.packets.WhipLowerGearPayload;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.WeakHashMap;

@EventBusSubscriber(modid = TrottingWagons.MOD_ID, value = Dist.CLIENT)
public class TWClientEvents {

    public static final KeyMapping HITCH_KEY = new KeyMapping(
            "key.trotting_wagons.hitch",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_R,
            "key.categories.trotting_wagons"
    );

    /** Small Ships scrolls the helm camera from 1 to 20. A wagon stops at half of that. */
    private static final double DRIVER_ZOOM_MIN = 1.0D;
    private static final double DRIVER_ZOOM_MAX = 10.0D;
    private static double driverZoom = 6.0D;
    private static boolean wasDriver;

    private static final int MAX_ICONS = 5;
    private static final int ICON_SIZE = 16;
    private static final int ICON_STEP = 17;
    private static final int ROW_HEIGHT = 16;
    private static final int TEXT_ICON_GAP = 4;
    /** 35 ticks is 1.75 seconds, inside the 1.5–2 second cycle window. */
    private static final int ICON_CYCLE_TICKS = 35;
    private static final Map<WagonBuild.Need, List<ItemStack>> NEED_DISPLAY = new WeakHashMap<>();
    private static WagonBuild.Need[] heldChassisBill;
    private static String heldPlanChoice = "";
    private static WagonBuild heldPlan = WagonBuild.none();

    @SubscribeEvent
    public static void onRenderHarnessed(RenderLivingEvent.Pre<?, ?> event) {
        if(!showHarnessed(event.getEntity()) || !(event.getEntity() instanceof Camel camel))
            return;
        camel.idleAnimationState.stop();
        camel.sitAnimationState.stop();
        camel.sitPoseAnimationState.stop();
        camel.sitUpAnimationState.stop();
        camel.dashAnimationState.stop();
    }

    private static boolean showHarnessed(LivingEntity entity) {
        return entity instanceof Mob mob && (mob instanceof AbstractHorse || mob instanceof Camel)
                && mob.isNoAi() && AbstractWagon.isHarnessed(mob);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if(minecraft.player == null)
            return;

        boolean driver = driving(minecraft);
        if(driver && !wasDriver)
            minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        else if(!driver && wasDriver)
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        wasDriver = driver;

        if(minecraft.screen != null)
            return;

        while(HITCH_KEY.consumeClick()) {
            if(minecraft.player.getVehicle() instanceof Mob)
                PacketDistributor.sendToServer(new HitchAnimalPayload());
        }
    }

    /** Third-person distance while the local player is the driver. Walls still cut it short. */
    @SubscribeEvent
    public static void onDriverCamera(CalculateDetachedCameraDistanceEvent event) {
        if(driving(Minecraft.getInstance()))
            event.setDistance((float)driverZoom);
    }

    /** Scroll up moves closer. The closest step is first person. Scroll down backs out, and the hotbar stays put. */
    @SubscribeEvent
    public static void onDriverScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if(!driving(minecraft))
            return;
        double delta = event.getScrollDeltaY();
        if(delta == 0.0D)
            return;
        if(minecraft.options.getCameraType().isFirstPerson()) {
            if(delta < 0.0D)
                minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            event.setCanceled(true);
            return;
        }
        double next = driverZoom - delta;
        if(next < DRIVER_ZOOM_MIN) {
            driverZoom = DRIVER_ZOOM_MIN;
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        } else
            driverZoom = Math.min(DRIVER_ZOOM_MAX, next);
        event.setCanceled(true);
    }

    private static boolean driving(Minecraft minecraft) {
        return minecraft.player != null
                && minecraft.player.getVehicle() instanceof AbstractWagon wagon
                && wagon.getControllingPassenger() == minecraft.player;
    }

    @SubscribeEvent
    public static void onAttackKey(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft minecraft = Minecraft.getInstance();
        if(!event.isAttack() || minecraft.player == null)
            return;
        if(!(minecraft.player.getMainHandItem().getItem() instanceof HorseWhipItem))
            return;
        if(!(minecraft.player.getVehicle() instanceof AbstractWagon wagon) || wagon.getControllingPassenger() != minecraft.player)
            return;
        event.setCanceled(true);
        event.setSwingHand(true);
        if(minecraft.player.getAttackStrengthScale(0.0F) < 0.9F)
            return;
        minecraft.player.resetAttackStrengthTicker();
        PacketDistributor.sendToServer(new WhipLowerGearPayload());
    }

    @SubscribeEvent
    public static void onRenderHud(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if(minecraft.player != null && minecraft.screen == null && minecraft.crosshairPickEntity instanceof Chassis chassis)
            drawBuildHint(event.getGuiGraphics(), minecraft, chassis);
        BaseWagon aimed = aimedBase(minecraft);
        if(aimed != null)
            drawBuildPlan(event.getGuiGraphics(), minecraft, aimed);
        if(minecraft.player == null || !(minecraft.player.getVehicle() instanceof AbstractWagon wagon))
            return;
        if(wagon.getControllingPassenger() != minecraft.player)
            return;
        GuiGraphics graphics = event.getGuiGraphics();
        int width = 182;
        int filled = (int)(wagon.speedFraction() * 183.0F);
        int x = (graphics.guiWidth() - width) / 2;
        int y = graphics.guiHeight() - 32 + 3;
        RenderSystem.enableBlend();
        graphics.blitSprite(ResourceLocation.withDefaultNamespace("hud/jump_bar_background"), x, y, width, 5);
        if(filled > 0)
            graphics.blitSprite(ResourceLocation.withDefaultNamespace("hud/jump_bar_progress"), width, 5, 0, 0, x, y, filled, 5);
        RenderSystem.disableBlend();
    }

    /** The bill follows the yellow frame, not only the white plate vanilla already picked. */
    private static BaseWagon aimedBase(Minecraft minecraft) {
        if(minecraft.player == null || minecraft.screen != null)
            return null;
        if(minecraft.crosshairPickEntity instanceof BaseWagon picked && picked.showsPlan())
            return picked;
        YellowRay.Strike strike = YellowRay.nearestWagon(minecraft.player);
        if(strike == null || !(strike.entity() instanceof BaseWagon wagon) || !wagon.showsPlan())
            return null;
        return YellowRay.isFirst(minecraft.player, minecraft.hitResult, strike) ? wagon : null;
    }

    private static void drawBuildHint(GuiGraphics graphics, Minecraft minecraft, Chassis chassis) {
        WagonBuild.Need[] bill = chassisBillForHud();
        Component[] lines = new Component[bill.length];
        for(int i = 0; i < bill.length; i++)
            lines[i] = Component.translatable("gui.trotting_wagons.build." + bill[i].name(), chassis.syncedCount(i), bill[i].required());
        drawBill(graphics, minecraft, lines, bill);
    }

    private static void drawBuildPlan(GuiGraphics graphics, Minecraft minecraft, BaseWagon wagon) {
        WagonBuild plan = planForHud(wagon);
        int size = plan.size();
        Component[] lines = new Component[size];
        WagonBuild.Need[] bill = new WagonBuild.Need[size];
        for(int i = 0; i < size; i++) {
            bill[i] = plan.needAt(i);
            lines[i] = Component.translatable("gui.trotting_wagons.build." + wagon.planName(i), wagon.planCount(i), wagon.planRequired(i));
        }
        drawBill(graphics, minecraft, lines, bill);
    }

    /** Left-align every line, then park matching item icons in a shared column to the right. */
    private static void drawBill(GuiGraphics graphics, Minecraft minecraft, Component[] lines, WagonBuild.Need[] bill) {
        int x = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() / 2 + 16;
        int maxTextWidth = 0;
        int maxIcons = 0;
        @SuppressWarnings("unchecked")
        List<ItemStack>[] shown = new List[lines.length];
        for(int i = 0; i < lines.length; i++) {
            maxTextWidth = Math.max(maxTextWidth, minecraft.font.width(lines[i]));
            shown[i] = visibleIcons(bill[i], minecraft);
            maxIcons = Math.max(maxIcons, shown[i].size());
        }
        int iconColumn = maxIcons == 0 ? 0 : (maxIcons - 1) * ICON_STEP + ICON_SIZE;
        int blockWidth = maxTextWidth + (iconColumn == 0 ? 0 : TEXT_ICON_GAP + iconColumn);
        int textX = x - blockWidth / 2;
        int iconX = textX + maxTextWidth + TEXT_ICON_GAP;
        for(int i = 0; i < lines.length; i++) {
            int rowY = y + i * ROW_HEIGHT;
            graphics.drawString(minecraft.font, lines[i], textX, rowY + (ROW_HEIGHT - 8) / 2, 0xFFFFFF, true);
            List<ItemStack> icons = shown[i];
            for(int n = 0; n < icons.size(); n++)
                graphics.renderItem(icons.get(n), iconX + n * ICON_STEP, rowY);
        }
    }

    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        NEED_DISPLAY.clear();
        heldChassisBill = null;
        heldPlanChoice = "";
        heldPlan = WagonBuild.none();
    }

    /** Keep the same Need instances across frames so the WeakHashMap cache can hit. */
    private static WagonBuild.Need[] chassisBillForHud() {
        WagonBuild.Need[] latest = WagonBuild.chassisBill();
        if(heldChassisBill != null && sameBill(heldChassisBill, latest))
            return heldChassisBill;
        heldChassisBill = latest;
        return latest;
    }

    private static WagonBuild planForHud(BaseWagon wagon) {
        String choice = wagon.choice();
        if(!choice.equals(heldPlanChoice)) {
            heldPlanChoice = choice;
            heldPlan = WagonBuild.forChoice(choice);
        }
        return heldPlan;
    }

    private static boolean sameBill(WagonBuild.Need[] held, WagonBuild.Need[] latest) {
        if(held.length != latest.length)
            return false;
        for(int i = 0; i < held.length; i++) {
            if(!held[i].name().equals(latest[i].name()) || held[i].required() != latest[i].required())
                return false;
        }
        return true;
    }

    private static List<ItemStack> visibleIcons(WagonBuild.Need need, Minecraft minecraft) {
        if(need == null)
            return List.of();
        List<ItemStack> display = displayItems(need);
        if(display.size() <= MAX_ICONS)
            return display;
        long time = minecraft.level != null ? minecraft.level.getGameTime() : System.currentTimeMillis() / 50L;
        long window = time / ICON_CYCLE_TICKS;
        List<ItemStack> shuffled = new ArrayList<>(display);
        Collections.shuffle(shuffled, new Random(window * 0x9E3779B97F4A7C15L ^ need.name().hashCode()));
        return shuffled.subList(0, MAX_ICONS);
    }

    private static List<ItemStack> displayItems(WagonBuild.Need need) {
        List<ItemStack> cached = NEED_DISPLAY.get(need);
        if(cached != null)
            return cached;
        List<ItemStack> matched = new ArrayList<>();
        for(Item item : BuiltInRegistries.ITEM) {
            if(item == Items.AIR)
                continue;
            ItemStack stack = new ItemStack(item);
            if(need.test().test(stack))
                matched.add(stack);
        }
        List<ItemStack> display = filterBronzeDisplay(matched);
        NEED_DISPLAY.put(need, display);
        return display;
    }

    /**
     * Hide bismuth bronze and black bronze icons when the matching regular bronze item is also accepted.
     * Gameplay still uses {@link WagonBuild.Need#test()}, so every bronze type remains usable.
     */
    private static List<ItemStack> filterBronzeDisplay(List<ItemStack> matched) {
        Set<String> paths = new HashSet<>();
        for(ItemStack stack : matched)
            paths.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath());
        List<ItemStack> display = new ArrayList<>();
        for(ItemStack stack : matched) {
            String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            if(path.contains("bismuth_bronze") || path.contains("black_bronze")) {
                String bronzePath = path.replace("bismuth_bronze", "bronze").replace("black_bronze", "bronze");
                if(paths.contains(bronzePath))
                    continue;
            }
            display.add(stack);
        }
        return display;
    }

    /** Advanced tooltips add item.durability beside the wheel's own line. */
    @SubscribeEvent
    public static void onWheelTooltip(ItemTooltipEvent event) {
        if(!(event.getItemStack().getItem() instanceof WheelItem))
            return;
        event.getToolTip().removeIf(line -> line.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals("item.durability"));
    }

    @SubscribeEvent
    public static void onScreenOpen(ScreenEvent.Opening event) {
        Minecraft minecraft = Minecraft.getInstance();
        if(!(event.getScreen() instanceof InventoryScreen) || minecraft.player == null)
            return;
        if(minecraft.player.getVehicle() instanceof AbstractWagon wagon && wagon.hasFixedSeats()) {
            event.setCanceled(true);
            PacketDistributor.sendToServer(new OpenWagonMenuPayload());
        }
    }

}
