package com.weavo.worker.infrastructure.messaging;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.ValueInstantiationException;
import tools.jackson.databind.json.JsonMapper;

/** JSON boundary for worker messages; it does not consume messages or decide job state. */
public class WorkerMessageJson<C> {
  private final ObjectMapper mapper;
  private final String commandName;
  private final Class<C> commandType;
  private final Map<String, Class<?>> eventTypes;
  private final Consumer<JsonNode> validateCommand;
  private final Consumer<JsonNode> validateEvent;
  private final Consumer<C> validateTypedCommand;

  protected WorkerMessageJson(
      String commandName,
      Class<C> commandType,
      Map<String, Class<?>> eventTypes,
      Consumer<JsonNode> validateCommand,
      Consumer<JsonNode> validateEvent,
      Consumer<C> validateTypedCommand) {
    this.commandName = commandName;
    this.commandType = commandType;
    this.eventTypes = Map.copyOf(eventTypes);
    this.validateCommand = validateCommand;
    this.validateEvent = validateEvent;
    this.validateTypedCommand = validateTypedCommand;
    mapper =
        JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
  }

  /**
   * Retains the JSON payload, including explicitly null and omitted optional fields. Use {@link
   * #commandPayload} for the corresponding typed view.
   */
  public CommandEnvelope<JsonNode> readCommand(String json) {
    JsonNode root = readTree(json);
    validateCommand.accept(root);
    JsonNode payload = root.get("payload");
    decodeCommand(payload);
    return new CommandEnvelope<>(
        root.get("format_version").intValue(),
        root.get("command_type").stringValue(),
        root.get("job_id").stringValue(),
        nullableText(root.get("parent_job_id")),
        root.get("requested_at").stringValue(),
        root.get("expires_at").stringValue(),
        payload);
  }

  /** Retains the raw payload; retries must preserve and reuse the original entire message. */
  public EventEnvelope<JsonNode> readEvent(String json) {
    JsonNode root = readTree(json);
    validateEvent.accept(root);
    JsonNode payload = root.get("payload");
    convert(payload, eventPayloadType(root.get("event_type").stringValue()));
    return new EventEnvelope<>(
        root.get("format_version").intValue(),
        root.get("event_type").stringValue(),
        root.get("event_id").stringValue(),
        root.get("job_id").stringValue(),
        root.get("occurred_at").stringValue(),
        payload);
  }

  /** Creates a new command from a typed payload, or re-emits an existing raw payload. */
  public String writeCommand(CommandEnvelope<?> command) {
    String json = write(Objects.requireNonNull(command, "command"));
    readCommand(json);
    return json;
  }

  /** Serializes an event. For a retry, reuse the stored original message instead. */
  public String writeEvent(EventEnvelope<?> event) {
    String json = write(Objects.requireNonNull(event, "event"));
    readEvent(json);
    return json;
  }

  /** The returned typed view is not used to regenerate an existing event's raw payload. */
  public <T> T commandPayload(CommandEnvelope<JsonNode> command, Class<T> type) {
    Objects.requireNonNull(command, "command");
    checkExpectedType(type, commandPayloadType(command.commandType()));
    validateCommand.accept(mapper.valueToTree(command));
    return type.cast(decodeCommand(command.payload()));
  }

  public <T> T eventPayload(EventEnvelope<JsonNode> event, Class<T> type) {
    Objects.requireNonNull(event, "event");
    checkExpectedType(type, eventPayloadType(event.eventType()));
    validateEvent.accept(mapper.valueToTree(event));
    return convert(event.payload(), type);
  }

  private JsonNode readTree(String json) {
    try {
      return mapper.readTree(Objects.requireNonNull(json, "json"));
    } catch (JacksonException exception) {
      var location = exception.getLocation();
      String message = "Invalid JSON message";
      if (location != null && location.getLineNr() > 0 && location.getColumnNr() > 0) {
        message += " at line " + location.getLineNr() + ", column " + location.getColumnNr();
      }
      throw ContractViolationException.fromRedactedCause(message, exception);
    }
  }

  private String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JacksonException exception) {
      throw ContractViolationException.fromRedactedCause(
          "Unable to serialize contract message", exception);
    }
  }

  private C decodeCommand(JsonNode payload) {
    C command = convert(payload, commandType);
    validateTypedCommand.accept(command);
    return command;
  }

  private <T> T convert(JsonNode payload, Class<T> type) {
    try {
      return mapper.treeToValue(payload, type);
    } catch (ValueInstantiationException exception) {
      throw ContractViolationException.fromRedactedCause(
          "$.payload violates " + exception.getType().getRawClass().getSimpleName() + " rules",
          Objects.requireNonNullElse(exception.getCause(), exception));
    } catch (JacksonException | IllegalArgumentException exception) {
      throw ContractViolationException.fromRedactedCause(
          "$.payload has an invalid shape", exception);
    }
  }

  private static void checkExpectedType(Class<?> actual, Class<?> expected) {
    if (!expected.equals(actual)) {
      throw new ContractViolationException("Payload type does not match message type");
    }
  }

  private Class<C> commandPayloadType(String type) {
    if (!commandName.equals(type)) {
      throw new ContractViolationException("Unsupported command_type");
    }
    return commandType;
  }

  private Class<?> eventPayloadType(String type) {
    Class<?> payloadType = type == null ? null : eventTypes.get(type);
    if (payloadType == null) {
      throw new ContractViolationException("Unsupported event_type");
    }
    return payloadType;
  }

  private static String nullableText(JsonNode value) {
    return value.isNull() ? null : value.stringValue();
  }
}
