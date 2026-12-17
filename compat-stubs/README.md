# 编译桩（compat-stubs）

第三方插件 API 的**编译桩**：只含类头与方法签名、不含任何实现，只在编译期出现。运行时生效的是服务器上真实插件的类，桩不进发布包。

## 为什么需要

桩用于「无公开构件或许可不许转发，且业务代码需要继承、实现其类型」的场合。本项目当前唯一的桩是 MythicMobs：构件所在仓库慢到不可用，且许可条款不允许把它的 jar 转发进本仓库；`AIAnswerPlaceholder` 需要继承它的占位符基类，反射表达不了。

桩让任何人克隆仓库后都能离线构建，又不违反第三方许可，也不用把几十兆的 jar 提交进仓库。

桩不是所有集成的默认方式：厂商有公开构件时用 `provided` 依赖，只需调用若干方法时用反射（如 GlobalMarketPlus）。选型规则见 `CLAUDE.md` §6.2。

## 目录

| 路径 | 内容 |
|------|------|
| `src/main/java/<第三方包名>/…` | 桩源码，由工具生成，**不要手工修改** |
| `<插件名>.roots` | 完整类清单：业务代码直接继承、实现或调用其成员的类型 |
| `src/main/stubgen.manifest` | 生成清单：首行记录生成所用的 jar，其后每行为 `F` 或 `O` 加二进制类名 |

生成工具与校验测试在主工程的 `src/test/java/com/zm/kilacraft/stubs/stubgen/`：`StubGen`（生成）、`ClassFile` 与 `Sig`（类文件与泛型签名解析）、`StubContractTest`（校验）。

## 两类桩

- **完整桩**（`roots` 清单里的类及其嵌套类，以及继承或实现了完整类型的类）：保留全部非私有成员。业务代码会继承、实现或调用它们。
- **不透明桩**：只保留类头，由签名引用自动带出，业务代码只把它当句柄传递。

## 重新生成

需要一个**参考 jar**（该插件的真实 jar），放在仓库根的 `lib/` 下，该目录不入库：

```bash
mvn -o -q clean test-compile
java -cp target/test-classes com.zm.kilacraft.stubs.stubgen.StubGen \
  --out compat-stubs/src/main/java \
  --jar lib/Mythic-Dist-5.12.0.jar \
  --full-file compat-stubs/mythicmobs.roots \
  --external org/bukkit/
```

`--external` 列出允许出现在签名里、无需生成桩的外部包前缀（如 Bukkit 类型）。工具会先按上次的清单删除旧产物，类型闭包缩小时不会留下过期桩。

遇到「引用了无法解析的类型」的报错，说明有成员的签名依赖了未列入 `--external` 的库：补上该前缀，或确认该成员确实用不到。

## 契约校验

`StubContractTest` 随 `mvn test` 运行：

- **发布包防护**（始终运行）：每个桩所在的包都必须有 shade 排除与覆盖率排除规则。
- **契约校验**（仓库根 `lib/` 下有参考 jar 时运行，没有则跳过）：逐个比对桩与真实类的字节码级签名，包括类型种类、类型参数、继承关系、每个成员的擦除签名与泛型签名、访问标志、`throws`、常量值、枚举常量顺序、注解的保留策略。
  - 对**生成桩所用的 jar**（记在清单首行）做全量严格比对。
  - 对 `lib/` 下的**其他版本**，只比对业务代码实际引用到的类型与成员，它们才是运行时链接的依赖。把服务器实际在用的版本放进 `lib/` 即可验证兼容性。

参考 jar 的匹配规则在 `src/test/resources/reference-jars.properties`，也可用 `-Dstub.reference.dir=<目录>` 或 `-Dstub.reference.jars=<路径;路径>` 指定。

## 为新的插件生成桩

先按 `CLAUDE.md` §6.2 确认该插件确实该走桩（无公开构件，且业务代码需要继承、实现其类型）；只需调用若干方法的，用反射封装即可，不要生成桩。确认后：

1. 取得该插件的真实 jar，放入 `lib/`。
2. 新建 `compat-stubs/<插件名>.roots`，列出业务代码**直接继承、实现或调用其成员**的类型。
3. 运行生成工具，`--jar` 指向该 jar、`--full-file` 指向新清单，按需追加 `--external`。
4. 在 `src/test/resources/reference-jars.properties` 加一行该 jar 的通配符。
5. 在 `pom.xml` 的 shade 过滤器与 JaCoCo 排除里各加一条该桩顶层包的规则，漏了会被测试拦下。
6. `mvn clean test`。

## 约束

- 桩不得包含任何实现，方法体一律抛 `UnsupportedOperationException`。
- 不要从 `target/classes` 目录直接加载插件，桩类会遮蔽服务器上真实的同名类；运行与分发一律使用 shade 后的 jar。
- 升级第三方插件的适配版本时，用新 jar 重新生成并跑契约校验。
