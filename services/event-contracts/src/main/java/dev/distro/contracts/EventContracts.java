package dev.distro.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entry point for contract tests. The schemas under {@code contracts/} are the agreement
 * between producer and consumers of each topic; changing one means both sides' tests rerun.
 */
public final class EventContracts {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private static final Map<String, JsonSchema> CACHE = new ConcurrentHashMap<>();

    private EventContracts() {
    }

    /** @return human-readable violations; empty means the payload honours the contract. */
    public static List<String> violations(String topic, String json) {
        try {
            JsonNode node = MAPPER.readTree(json);
            Set<ValidationMessage> errors = schema(topic).validate(node);
            return errors.stream().map(ValidationMessage::getMessage).sorted().toList();
        } catch (IOException e) {
            return List.of("not valid JSON: " + e.getMessage());
        }
    }

    /** Throws with every violation listed, for use directly in a test. */
    public static void assertHonours(String topic, String json) {
        List<String> violations = violations(topic, json);
        if (!violations.isEmpty()) {
            throw new AssertionError("Payload breaks the '" + topic + "' contract: " + violations + "\n" + json);
        }
    }

    /** Canonical example payload a consumer must be able to process. */
    public static String example(String topic) {
        return read("contracts/examples/" + topic + ".json");
    }

    private static JsonSchema schema(String topic) {
        return CACHE.computeIfAbsent(topic, t -> {
            SchemaValidatorsConfig config = SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build();
            return FACTORY.getSchema(read("contracts/" + t + ".schema.json"), config);
        });
    }

    private static String read(String path) {
        try (InputStream in = EventContracts.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("No contract resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
