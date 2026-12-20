package io.github.mdmusahub.jpaadmin.service;

import io.github.mdmusahub.jpaadmin.metadata.AdminEntity;
import io.github.mdmusahub.jpaadmin.metadata.AdminField;
import io.github.mdmusahub.jpaadmin.web.view.FormView;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Lob;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import java.util.List;
import java.util.Locale;

/** A form-only lookup. Both search and ID verification use the same metadata and scalar projection. */
final class RelationPicker {
    private final EntityManager manager;
    private final AdminEntity target;
    private final Relation relation;

    RelationPicker(EntityManager manager, AdminEntity target, Relation relation) {
        this.manager = manager;
        this.target = target;
        this.relation = relation;
    }

    static boolean protectedName(String name) {
        String normalized = name.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return normalized.contains("password") || normalized.contains("token");
    }

    boolean available() {
        return relation.labelAttribute() != null
                && Members.annotation(target.type(), relation.labelAttribute(), Lob.class) == null;
    }

    record Choice(Object id, FormView.Option option) {}

    Choice resolve(String text) {
        if (!available() || text == null || text.isBlank()) {
            return null;
        }
        Object id = IdConverter.convert(target, text).orElse(null);
        if (id == null) {
            return null;
        }
        return query(id, null).stream().filter(choice -> choice.option().value().equals(text)).findFirst().orElse(null);
    }

    FormView.Field field(AdminField source, boolean required, String text, String search, String error) {
        Choice chosen = resolve(text);
        FormView.Option selected = chosen == null ? null : chosen.option();
        List<FormView.Option> matches = List.of();
        String status = null;
        if (search != null) {
            String term = search.strip();
            if (term.codePointCount(0, term.length()) < 2) {
                status = "Enter at least two characters.";
            } else {
                matches = query(null, term).stream().map(Choice::option).toList();
                status = matches.isEmpty() ? "No matches. Try another label." : "Choose a match below.";
            }
        }
        return new FormView.Field(source.name(), source.label(), FormView.Field.InputType.RELATION_PICKER,
                selected == null ? null : selected.value(), required,
                "Search by label with at least two characters. Up to 20 matches are shown.",
                matches, error, null, selected, status);
    }

    private List<Choice> query(Object idValue, String term) {
        CriteriaBuilder builder = manager.getCriteriaBuilder();
        CriteriaQuery<Tuple> select = builder.createTupleQuery();
        Root<?> root = select.from(target.type());
        Path<?> id = root.get(relation.idAttribute());
        Path<String> label = root.get(relation.labelAttribute());
        select.multiselect(id, label);
        Object value;
        if (term == null) {
            select.where(builder.equal(id, builder.parameter(IdConverter.parameterType(target), "lookup")));
            value = idValue;
        } else {
            select.where(builder.like(builder.lower(label), builder.parameter(String.class, "lookup"), FilterPredicates.ESCAPE));
            select.orderBy(builder.asc(label), builder.asc(id));
            value = FilterPredicates.containsPattern(term);
        }
        return manager.createQuery(select).setParameter("lookup", value).setMaxResults(term == null ? 1 : 20)
                .getResultList().stream().map(row -> {
                    Object key = row.get(0);
                    return new Choice(key, new FormView.Option(CellFormatter.id(key),
                            CellFormatter.relation(row.get(1), key).display()));
                }).toList();
    }
}
