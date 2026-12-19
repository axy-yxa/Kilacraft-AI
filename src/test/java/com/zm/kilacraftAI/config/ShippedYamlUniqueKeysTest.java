package com.zm.kilacraftAI.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 出厂 yml 的同一映射里不得有重复键。
 *
 * <p>重复键在加载时不报错、后者静默覆盖前者：被覆盖的那一列看起来还在，实际早已不生效。
 * 把全部出厂 yml 读成节点树逐层查重——构造成对象之前节点树里重复的键都还在。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class ShippedYamlUniqueKeysTest {

    @Test
    @DisplayName("所有出厂 yml 都没有重复键")
    void noShippedYamlHasDuplicateKeys() throws IOException {
        List<Path> files;
        try (Stream<Path> all = Files.walk(Path.of("src/main/resources"))) {
            files = all.filter(p -> p.toString().endsWith(".yml")).sorted().toList();
        }
        assertTrue(files.size() > 20, "没有扫到出厂 yml: " + files.size());

        List<String> problems = new ArrayList<>();
        for (Path file : files) {
            try (InputStream in = Files.newInputStream(file)) {
                collectDuplicates(new Yaml().compose(new InputStreamReader(in, StandardCharsets.UTF_8)), problems, file.toString());
            } catch (YAMLException e) {
                problems.add(file + " → 无法解析: " + e.getMessage());
            }
        }
        assertTrue(problems.isEmpty(), () -> "重复键在加载时被后者静默覆盖：\n" + String.join("\n", problems));
    }

    private static void collectDuplicates(Node node, List<String> problems, String path) {
        if (node instanceof MappingNode mapping) {
            Set<String> seen = new HashSet<>();
            for (NodeTuple tuple : mapping.getValue()) {
                String key = keyOf(tuple.getKeyNode());
                if (!seen.add(key)) {
                    problems.add(path + " → 重复键「" + key + "」");
                }
                collectDuplicates(tuple.getValueNode(), problems, path + "/" + key);
            }
        } else if (node instanceof SequenceNode sequence) {
            for (Node item : sequence.getValue()) {
                collectDuplicates(item, problems, path);
            }
        }
    }

    private static String keyOf(Node keyNode) {
        return keyNode instanceof ScalarNode scalar ? scalar.getValue() : keyNode.getNodeId() + "@" + keyNode.getStartMark().getLine();
    }
}
