package com.zm.kilacraftAI.service.event;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ServerEventTypeEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.db.dao.ServerEventDao;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.model.event.ServerEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * GlobalMarketPlus 事件采集器
 *
 * <p>监听 GMP 官方事件，写入 kca_server_event 表。
 * 与 EventCollector 职责分离，不侵入 Skill 代码。</p>
 *
 * <p>事件关联说明：市场事件以卖家视角采集（卖家离线时才能看到
 * "你的商品已售出"和"收到钱款"的通知）。</p>
 *
 * <p>GMP 未发布公共 Maven 构件，事件类在运行期按类名反射注册，
 * 事件字段亦经反射读取：GMP 缺失或事件签名变动时仅跳过采集。</p>
 *
 * @author Zm_Mmm
 * @since 2026-05-27
 */
public class MarketEventCollector implements Listener {

    private static final String LOG_PREFIX = "市场事件";

    /**
     * 上架商品事件
     */
    private static final String EVENT_MERCHANDISE_SELL = "studio.trc.bukkit.globalmarketplus.api.event.MerchandiseSellEvent";

    /**
     * 交易结果事件
     */
    private static final String EVENT_TRANSACTION_RESULT = "studio.trc.bukkit.globalmarketplus.api.event.TransactionResultEvent";

    /**
     * 交易结果枚举中代表成交的常量名
     */
    private static final String RESULT_SUCCESSFUL = "SUCCESSFUL";

    private final DatabaseManager databaseManager;
    private volatile ServerEventDao eventDao;
    /**
     * 当前服务器标识（群组服区分）
     */
    private volatile String serverId;

    public MarketEventCollector(DatabaseManager databaseManager, String serverId) {
        this.databaseManager = databaseManager;
        this.eventDao = new ServerEventDao(databaseManager.getTablePrefix());
        this.serverId = serverId != null ? serverId : "";
    }

    /**
     * 注册 GMP 事件监听（GMP 事件类不存在时静默跳过）
     *
     * @param plugin 注册用插件实例
     */
    public void register(Plugin plugin) {
        registerEvent(plugin, EVENT_MERCHANDISE_SELL, this::onMerchandiseSell);
        registerEvent(plugin, EVENT_TRANSACTION_RESULT, this::onTransactionResult);
    }

    /**
     * 热重载配置
     *
     * @param serverId 新的 server_id 值
     */
    public void refreshConfig(String serverId) {
        this.serverId = serverId != null ? serverId : "";
        this.eventDao = new ServerEventDao(databaseManager.getTablePrefix());
    }

    /**
     * 上架出售商品 → MARKET_ITEM_LISTED
     */
    private void onMerchandiseSell(Event event) {
        if (!(call(event, "getPlayer") instanceof Player player)) {
            return;
        }
        String itemName = itemTypeName(call(event, "getItem"));
        int amount = asInt(call(event, "getAmount"));
        String price = String.format("%.1f", asDouble(call(event, "getPrice")));
        submitEvent(ServerEventTypeEnum.MARKET_ITEM_LISTED, player.getUniqueId(), I18nService.tr("{} x{} 价格{}", itemName, amount, price));
    }

    /**
     * 交易完成后 → MARKET_ITEM_SOLD + MARKET_MONEY_RECEIVED（均关联卖家）
     *
     * <p>使用 TransactionResultEvent（交易确认后触发），从 TransactionResult 获取真实的价格和数量。
     * 只记录成功的交易，过滤掉余额不足、过期、不存在等失败情况。</p>
     */
    private void onTransactionResult(Event event) {
        Object result = call(event, "getResult");
        Object resultType = call(result, "getResultType");
        if (!(resultType instanceof Enum<?> type) || !RESULT_SUCCESSFUL.equals(type.name())) {
            return;
        }

        Object merchandise = call(event, "getMerchandise");
        if (!(call(merchandise, "getOwnerUUID") instanceof UUID sellerUuid)) {
            return;
        }

        String itemDesc = itemTypeName(call(merchandise, "getItem")) + " x" + asInt(call(result, "getAmount"));
        String priceDesc = String.format("%.1f", asDouble(call(result, "getPrice")));

        // 商品售出（卖家视角）
        submitEvent(ServerEventTypeEnum.MARKET_ITEM_SOLD, sellerUuid, itemDesc);

        // 收到钱款（卖家视角）
        submitEvent(ServerEventTypeEnum.MARKET_MONEY_RECEIVED, sellerUuid, priceDesc);
    }

    /**
     * 按类名注册监听：GMP 未安装或其事件类不存在时跳过
     */
    private void registerEvent(Plugin plugin, String eventClassName, Consumer<Event> handler) {
        Class<?> rawClass;
        try {
            rawClass = Class.forName(eventClassName);
        } catch (ClassNotFoundException | LinkageError e) {
            PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("市场事件类不存在，跳过采集: {}", eventClassName));
            return;
        }
        if (!Event.class.isAssignableFrom(rawClass)) {
            PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("市场事件类不存在，跳过采集: {}", eventClassName));
            return;
        }

        @SuppressWarnings("unchecked")
        Class<? extends Event> eventClass = (Class<? extends Event>) rawClass;
        Bukkit.getPluginManager().registerEvent(eventClass, this, EventPriority.MONITOR, (listener, event) -> handler.accept(event), plugin, true);
    }

    private void submitEvent(ServerEventTypeEnum type, UUID playerUuid, String data) {
        final String currentServerId = this.serverId;
        FoliaCompat.getIOPool().submit(() -> {
            try (var conn = databaseManager.getConnection()) {
                eventDao.insert(conn, ServerEvent.of(type, playerUuid, data), currentServerId);
            } catch (Exception e) {
                PluginLoggerUtil.error(LOG_PREFIX, "写入市场事件失败: {}", e.getMessage());
            }
        });
    }

    /**
     * 物品的 Material 名，物品缺失时返回 UNKNOWN
     */
    private static String itemTypeName(Object item) {
        return item instanceof ItemStack stack ? stack.getType().name() : "UNKNOWN";
    }

    /**
     * 按「方法名 + 无参」反射调用实例方法
     *
     * @return 调用结果，方法不存在或调用异常时返回 null
     */
    private static Object call(Object target, String name) {
        if (target == null) return null;
        try {
            Method method = target.getClass().getMethod(name);
            return method.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static int asInt(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static double asDouble(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0.0;
    }
}