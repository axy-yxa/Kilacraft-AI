package com.zm.kilacraftAI.compat.globalmarketplus;

import com.zm.kilacraftAI.common.util.BukkitCommandUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.globalmarketplus.model.MailItem;
import com.zm.kilacraftAI.compat.globalmarketplus.model.MarketItem;
import com.zm.kilacraftAI.compat.globalmarketplus.model.MarketItemDetail;
import com.zm.kilacraftAI.compat.globalmarketplus.model.MarketStats;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * GlobalMarketPlus API 调用工具类
 *
 * <p>封装 GlobalMarketPlus 插件的真实 API 调用</p>
 * <p>GlobalMarketPlus 未发布公共 Maven 构件，故所有读操作经反射完成：插件缺失、类缺失或
 * API 签名变动时返回空结果，写操作仍走命令派发，不依赖其 API 类。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-30
 */
public class GlobalMarketPlusAPI {

    private static final String CLASS_GLOBAL_MARKET = "studio.trc.bukkit.globalmarketplus.api.GlobalMarket";
    private static final String CLASS_MERCHANT = "studio.trc.bukkit.globalmarketplus.api.Merchant";
    private static final String CLASS_ECONOMY = "studio.trc.bukkit.globalmarketplus.hook.GlobalMarketEconomy";
    private static final String LOG_PREFIX = "市场插件";

    /**
     * 检查 GlobalMarketPlus 插件是否可用（已安装且已启用）
     *
     * @return true=已安装可用，false=未安装或不可用
     */
    public static boolean isAvailable() {
        return Bukkit.getPluginManager().getPlugin("GlobalMarketPlus") != null;
    }

    /**
     * 获取 GlobalMarket 实例
     *
     * @return GlobalMarket 实例，如果插件未安装则返回 null
     */
    private static Object getGlobalMarket() {
        if (!isAvailable()) {
            return null;
        }
        Object market = callStatic(CLASS_GLOBAL_MARKET, "getGlobalMarket");
        if (market == null) {
            PluginLoggerUtil.error(LOG_PREFIX, "获取GlobalMarket实例失败");
        }
        return market;
    }

    /**
     * 按玩家获取 Merchant 实例
     */
    private static Object getMerchant(Player player) {
        return callStatic(CLASS_MERCHANT, "getMerchant", player);
    }

    /**
     * 按玩家名获取 Merchant 实例
     */
    private static Object getMerchant(String playerName) {
        return callStatic(CLASS_MERCHANT, "getMerchant", playerName);
    }

    /**
     * 获取玩家余额（默认货币单位）
     *
     * @param player 玩家对象
     * @return 余额，如果插件未安装则返回 -1
     */
    public static double getBalance(Player player) {
        if (!isAvailable() || player == null) {
            return -1;
        }

        try {
            Object merchant = getMerchant(player);
            if (merchant == null) {
                return -1;
            }

            // 优先使用 Vault 经济系统
            Object vault = staticField(CLASS_ECONOMY, "VAULT");
            if (vault != null) {
                Object balance = call(merchant, "getBalance", vault);
                if (balance instanceof Number n && n.doubleValue() >= 0.0) {
                    return n.doubleValue();
                }
            }

            // 使用默认货币
            Object defaultBalance = call(merchant, "getDefaultBalance");
            return defaultBalance instanceof Number n ? n.doubleValue() : -1;
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("获取玩家余额失败: {}", player.getName()), e);
            return -1;
        }
    }

    /**
     * 获取匹配的物品列表（包含完整商品信息）
     *
     * @param itemName 物品名称
     * @return 商品信息列表（已按价格从低到高排序），如果未找到则返回空列表
     */
    public static List<MarketItem> getMatchingItems(String itemName) {
        if (!isAvailable() || itemName == null) {
            return new ArrayList<>();
        }

        try {
            List<Object> matched = filterMerchandises(itemName);
            if (matched.isEmpty()) {
                return new ArrayList<>();
            }

            List<MarketItem> result = new ArrayList<>();
            for (Object merch : matched) {
                String rawItemName = itemDisplayName(call(merch, "getItem"));
                // 使用 getInitialAmount() 获取此 listing 的实际数量
                result.add(new MarketItem(rawItemName, rawItemName, price(call(merch, "getPrice")), amount(call(merch, "getInitialAmount"))));
            }

            // 按价格从低到高排序
            result.sort(Comparator.comparingDouble(MarketItem::getPrice));
            return result;
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("搜索市场商品失败: {}", itemName), e);
            return new ArrayList<>();
        }
    }

    /**
     * 获取匹配物品的详细信息（包含卖家信息）
     *
     * @param itemName 物品名称
     * @return 商品详细信息列表（已按价格从低到高排序）
     */
    public static List<MarketItemDetail> getMatchingItemsDetail(String itemName) {
        if (!isAvailable() || itemName == null) {
            return new ArrayList<>();
        }

        try {
            List<MarketItemDetail> result = new ArrayList<>();
            for (Object merch : filterMerchandises(itemName)) {
                result.add(toDetail(merch));
            }

            result.sort(Comparator.comparingDouble(MarketItemDetail::getPrice));
            return result;
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("获取商品详情失败: {}", itemName), e);
            return new ArrayList<>();
        }
    }

    /**
     * 计算购买指定数量物品的最优总价（从便宜到贵购买，考虑实际库存）
     *
     * @param itemName       物品名称
     * @param quantityNeeded 需要购买的数量
     * @return 最优总价，如果库存不足则返回 -1
     */
    public static double calculateOptimalPrice(String itemName, int quantityNeeded) {
        if (quantityNeeded <= 0) {
            return 0.0;
        }

        List<MarketItem> items = getMatchingItems(itemName);
        if (items.isEmpty()) {
            return -1;
        }

        double totalPrice = 0.0;
        int remaining = quantityNeeded;

        // 从便宜到贵依次购买（已排序）
        for (MarketItem item : items) {
            if (remaining <= 0) {
                break;
            }

            // 此 listing 可以购买的数量
            int canBuy = Math.min(remaining, item.getAmount());
            totalPrice += canBuy * item.getPrice();
            remaining -= canBuy;
        }

        // 如果还有剩余需求，说明库存不足
        if (remaining > 0) {
            return -1;
        }
        return totalPrice;
    }

    /**
     * 获取所有市场商品列表
     *
     * @return 商品列表（格式：物品名: $价格）
     */
    public static List<String> getAllMarketItems() {
        if (!isAvailable()) {
            return null;
        }

        try {
            List<Object> allItems = allMerchandises();
            if (allItems == null) {
                return null;
            }

            // 转换为字符串列表
            return allItems.stream().filter(Objects::nonNull).map(merch -> {
                String itemName = itemDisplayName(call(merch, "getItem"));
                return itemName + ": $" + String.format("%.2f", price(call(merch, "getPrice")));
            }).collect(Collectors.toList());

        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, "获取市场物品列表失败", e);
            return null;
        }
    }

    /**
     * 获取玩家自己在售的商品
     *
     * @param player 玩家对象
     * @return 玩家商品列表
     */
    public static List<MarketItemDetail> getMyMerchandises(Player player) {
        if (!isAvailable() || player == null) {
            return new ArrayList<>();
        }

        try {
            return toDetails(call(getMerchant(player), "getMerchandises"));
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("获取我的商品列表失败: {}", player.getName()), e);
            return new ArrayList<>();
        }
    }

    /**
     * 获取指定卖家在售的商品
     *
     * <p>通过 {@code Merchant.getMerchant(String)} 按玩家名获取商家实例，
     * 再调用 {@code Merchant.getMerchandises()} 获取该商家的全部商品。</p>
     *
     * @param sellerName 卖家玩家名
     * @return 卖家的商品列表（按价格排序），无商品或异常时返回空列表
     */
    public static List<MarketItemDetail> getSellerMerchandises(String sellerName) {
        if (!isAvailable() || sellerName == null || sellerName.isEmpty()) {
            return new ArrayList<>();
        }

        try {
            return toDetails(call(getMerchant(sellerName), "getMerchandises"));
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("获取卖家商品列表失败: {}", sellerName), e);
            return new ArrayList<>();
        }
    }

    /**
     * 获取玩家邮箱待领取邮件
     *
     * @param player 玩家对象
     * @return 邮件列表
     */
    public static List<MailItem> getMailboxItems(Player player) {
        if (!isAvailable() || player == null) {
            return new ArrayList<>();
        }

        try {
            Object mailbox = call(getMerchant(player), "getMailbox");
            if (mailbox == null) {
                return new ArrayList<>();
            }

            Object mails = call(mailbox, "getItemMails");
            if (!(mails instanceof Collection<?> mailList) || mailList.isEmpty()) {
                return new ArrayList<>();
            }

            List<MailItem> result = new ArrayList<>();
            for (Object mail : mailList) {
                if (mail == null) continue;
                Object item = call(mail, "getItem");
                String itemName = itemDisplayName(item);
                int amount = item instanceof ItemStack stack ? stack.getAmount() : 0;
                result.add(new MailItem(itemName, amount, asString(call(mail, "getSenderName")), asLong(call(mail, "getSendingTime"))));
            }

            return result;
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("获取邮箱物品失败: {}", player.getName()), e);
            return new ArrayList<>();
        }
    }

    /**
     * 获取市场统计信息
     *
     * @return 市场统计
     */
    public static MarketStats getMarketStats() {
        if (!isAvailable()) {
            return new MarketStats(0, 0);
        }

        try {
            List<Object> allItems = allMerchandises();
            if (allItems == null || allItems.isEmpty()) {
                return new MarketStats(0, 0);
            }

            // 统计卖家数量
            Set<UUID> sellers = new HashSet<>();
            for (Object merch : allItems) {
                if (call(merch, "getOwnerUUID") instanceof UUID owner) {
                    sellers.add(owner);
                }
            }

            return new MarketStats(allItems.size(), sellers.size());
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_PREFIX, "获取市场统计信息失败", e);
            return new MarketStats(0, 0);
        }
    }

    /**
     * 领取邮箱物品
     *
     * @param player 玩家
     * @param target "all" 或指定邮件 UID
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> pickupMail(Player player, String target) {
        String command = "mailbox pickup " + target;
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 领取邮件: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 发起物品收购（求购）
     *
     * @param player   玩家
     * @param price    单价（定金）
     * @param quantity 数量
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> buyItem(Player player, double price, int quantity) {
        String command = String.format("market buy %.2f %d", price, quantity);
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 发起收购: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 下架指定商品
     *
     * @param player 发起下架的玩家
     * @param uid    商品 UID
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> cancelMerchandise(Player player, long uid) {
        String command = "gmp merchandise remove " + uid;
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 下架商品: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 转账
     *
     * @param player 付款玩家
     * @param target 收款玩家名
     * @param amount 金额
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> transferMoney(Player player, String target, double amount) {
        String command = String.format("gmp money pay %s %.2f", target, amount);
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 转账: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 发起拍卖
     *
     * @param player      玩家
     * @param startingBid 起拍价
     * @param quantity    数量
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> auctionItem(Player player, double startingBid, int quantity) {
        String command = String.format("auction start %.2f %d", startingBid, quantity);
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 发起拍卖: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 批量出售背包内同类物品
     *
     * @param player 玩家
     * @param price  单价
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> sellInventory(Player player, double price) {
        String command = String.format("market sellInventory %.2f", price);
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 批量出售: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 批量收购背包内同类物品
     *
     * @param player 玩家
     * @param price  定金（单价）
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> buyInventory(Player player, double price) {
        String command = String.format("market buyInventory %.2f", price);
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 批量收购: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 搜索商品（打开购买 GUI）
     *
     * @param player       玩家
     * @param materialName 英文 Material 名（已通过 Material.matchMaterial 校验）
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> searchItem(Player player, String materialName) {
        String command = "market search item:" + materialName.toUpperCase();
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 搜索商品: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 上架玩家手中的商品
     *
     * @param player   玩家
     * @param price    单价（必须 > 0）
     * @param quantity 数量（必须 > 0）
     * @return CompletableFuture<Boolean> 命令执行结果
     */
    public static CompletableFuture<Boolean> sellItem(Player player, double price, int quantity) {
        String command = String.format("market sell %.2f %d", price, quantity);
        PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("代玩家 {} 上架商品: /{}", player.getName(), command));
        return BukkitCommandUtil.dispatchAsync(player, command);
    }

    /**
     * 获取物品的市场参考价格（最低在售价）
     *
     * <p>复用已有的 getMatchingItems 方法，返回最低单价用于上架参考。</p>
     *
     * @param itemName 物品英文名
     * @return 最低价格，无在售时返回 -1
     */
    public static double getItemReferencePrice(String itemName) {
        List<MarketItem> items = getMatchingItems(itemName);
        if (items.isEmpty()) {
            return -1;
        }
        // getMatchingItems 已按价格升序排列
        return items.get(0).getPrice();
    }

    /**
     * 全市场商品列表，不可用时返回 null
     */
    private static List<Object> allMerchandises() {
        Object market = getGlobalMarket();
        if (market == null) {
            return null;
        }
        Object merchandises = call(market, "getMerchandises");
        if (!(merchandises instanceof Collection<?> list)) {
            return null;
        }
        List<Object> items = new ArrayList<>();
        for (Object merch : list) {
            if (merch != null && call(merch, "getItem") != null) {
                items.add(merch);
            }
        }
        return items;
    }

    /**
     * 按物品名筛选商品：先模糊包含匹配，再优先精确匹配（如搜"钻石"排除"钻石剑"）
     */
    private static List<Object> filterMerchandises(String itemName) {
        List<Object> allItems = allMerchandises();
        if (allItems == null || allItems.isEmpty()) {
            return new ArrayList<>();
        }

        String lowerItemName = itemName.toLowerCase();
        List<Object> matched = new ArrayList<>();
        for (Object merch : allItems) {
            if (itemDisplayName(call(merch, "getItem")).toLowerCase().contains(lowerItemName)) {
                matched.add(merch);
            }
        }
        if (matched.isEmpty()) {
            return matched;
        }

        // 精确匹配：物品名等于搜索词，或者是搜索词的复数形式
        List<Object> exact = new ArrayList<>();
        for (Object merch : matched) {
            String displayName = itemDisplayName(call(merch, "getItem")).toLowerCase();
            if (displayName.equals(lowerItemName) || displayName.equals(lowerItemName + "s")) {
                exact.add(merch);
            }
        }
        return exact.isEmpty() ? matched : exact;
    }

    /**
     * 把商品对象转为详情模型，按价格升序排序
     */
    private static List<MarketItemDetail> toDetails(Object merchandises) {
        List<MarketItemDetail> result = new ArrayList<>();
        if (!(merchandises instanceof Collection<?> list) || list.isEmpty()) {
            return result;
        }
        for (Object merch : list) {
            if (merch == null || call(merch, "getItem") == null) continue;
            result.add(toDetail(merch));
        }
        result.sort(Comparator.comparingDouble(MarketItemDetail::getPrice));
        return result;
    }

    private static MarketItemDetail toDetail(Object merch) {
        String rawItemName = itemDisplayName(call(merch, "getItem"));
        return new MarketItemDetail(rawItemName, rawItemName, price(call(merch, "getPrice")),
                amount(call(merch, "getInitialAmount")), asString(call(merch, "getOwnerName")), asLong(call(merch, "getMerchandiseUID")));
    }

    /**
     * 物品展示名：优先自定义名称，回退 Material 名
     */
    private static String itemDisplayName(Object item) {
        if (!(item instanceof ItemStack stack)) {
            return "";
        }
        return stack.hasItemMeta() && stack.getItemMeta() != null && stack.getItemMeta().hasDisplayName()
                ? stack.getItemMeta().getDisplayName()
                : stack.getType().name();
    }

    private static double price(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static int amount(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static String asString(Object value) {
        return value instanceof String s ? s : "";
    }

    private static long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    /**
     * 按「方法名 + 参数个数 + 参数类型兼容」反射调用实例方法，屏蔽各版本 GMP 的签名差异
     *
     * @return 调用结果，方法不存在或调用异常时返回 null
     */
    private static Object call(Object target, String name, Object... args) {
        if (target == null) return null;
        Method method = findMethod(target.getClass(), name, args);
        if (method == null) {
            return null;
        }
        try {
            return method.invoke(target, args);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("GlobalMarketPlus API 调用失败: {}", name), e);
            return null;
        }
    }

    /**
     * 调用静态方法
     */
    private static Object callStatic(String className, String name, Object... args) {
        try {
            Method method = findMethod(Class.forName(className), name, args);
            if (method == null) {
                return null;
            }
            return method.invoke(null, args);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("GlobalMarketPlus API 调用失败: {}", name), e);
            return null;
        }
    }

    /**
     * 读取静态字段（如 GlobalMarketEconomy.VAULT）
     */
    private static Object staticField(String className, String fieldName) {
        try {
            return Class.forName(className).getField(fieldName).get(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String name, Object[] args) {
        for (Method method : type.getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            Class<?>[] params = method.getParameterTypes();
            boolean compatible = true;
            for (int i = 0; i < params.length; i++) {
                if (!isCompatible(params[i], args[i])) {
                    compatible = false;
                    break;
                }
            }
            if (compatible) {
                return method;
            }
        }
        return null;
    }

    private static boolean isCompatible(Class<?> param, Object arg) {
        if (arg == null) {
            return !param.isPrimitive();
        }
        if (param.isInstance(arg)) {
            return true;
        }
        if (arg instanceof Number) {
            return param == int.class || param == Integer.class || param == long.class || param == Long.class
                    || param == double.class || param == Double.class || param == float.class || param == Float.class;
        }
        if (arg instanceof Boolean) {
            return param == boolean.class || param == Boolean.class;
        }
        return false;
    }
}