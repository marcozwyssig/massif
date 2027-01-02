package info.zwyssig.massif.openbao;

import java.util.Map;
import java.util.Optional;

/**
 * A secret's fields by name. A field that is a number, a list or an object is there as its JSON text; a field that is
 * {@code null} in the store is left out.
 */
public record Secret(Map<String, String> fields) {

    public Secret {
        fields = Map.copyOf(fields);
    }

    /** The field, or empty when the secret has none of that name or it is blank. */
    public Optional<String> field(String name) {
        return Optional.ofNullable(fields.get(name)).filter(value -> !value.isBlank());
    }

    /** The names of the fields, without a value. */
    @Override
    public String toString() {
        return "Secret" + fields.keySet().stream().sorted().toList();
    }
}
