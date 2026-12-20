package io.github.mdmusahub.jpaadmin.storage;

import io.github.mdmusahub.jpaadmin.annotation.AdminUpload;
import io.github.mdmusahub.jpaadmin.metadata.AdminEntityRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import java.lang.reflect.AnnotatedElement;
import java.util.ArrayList;
import java.util.List;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ReflectionUtils;

/** Internal transactional reads for local maintenance, including fields outside the console registry. */
public class UploadCleanupQueries {
    private record Column(Class<?> type, String name) {}

    private final EntityManager manager;
    private final AdminEntityRegistry registry;
    private final List<Column> columns;

    public UploadCleanupQueries(EntityManager manager, AdminEntityRegistry registry) {
        this.manager = manager;
        this.registry = registry;
        this.columns = discover(manager);
    }

    private static List<Column> discover(EntityManager manager) {
        if (manager == null) {
            return List.of();
        }
        List<Column> found = new ArrayList<>();
        for (EntityType<?> entity : manager.getMetamodel().getEntities()) {
            Class<?> type = entity.getJavaType();
            if (type == null) {
                return List.of();
            }
            for (Attribute<?, ?> attribute : entity.getAttributes()) {
                if (attribute.getJavaType() == String.class && upload(type, attribute)) {
                    found.add(new Column(type, attribute.getName()));
                }
            }
        }
        return List.copyOf(found);
    }

    // Match the scanner's field, property and mapped superclass conventions before visibility filtering.
    private static boolean upload(Class<?> type, Attribute<?, ?> attribute) {
        String name = attribute.getName();
        String suffix = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        return (attribute.getJavaMember() instanceof AnnotatedElement member && annotated(member))
                || annotated(ReflectionUtils.findField(type, name))
                || annotated(ReflectionUtils.findMethod(type, "get" + suffix))
                || annotated(ReflectionUtils.findMethod(type, "is" + suffix));
    }

    private static boolean annotated(AnnotatedElement element) {
        return element != null && element.isAnnotationPresent(AdminUpload.class);
    }

    /** The original read-only report remains the source of candidates. */
    @Transactional(readOnly = true)
    public OrphanUploadReport.Report report(LocalStorageProvider provider, UploadTargets targets) {
        if (columns.isEmpty()) {
            throw new IllegalStateException("Upload metadata unavailable");
        }
        return OrphanUploadReport.find(provider, targets, registry, manager);
    }

    /** Look for the generated filename independently of storage aliases or changes to the serving prefix.
     * Select only a constant, including for hidden or excluded entities. Each check gets a fresh transaction. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public boolean held(StoredFile file) {
        if (columns.isEmpty()) {
            return true;
        }
        String name = file.key().substring(file.key().lastIndexOf('/') + 1);
        CriteriaBuilder builder = manager.getCriteriaBuilder();
        for (Column column : columns) {
            CriteriaQuery<Integer> query = builder.createQuery(Integer.class);
            Root<?> root = query.from(column.type());
            ParameterExpression<String> pattern = builder.parameter(String.class);
            query.select(builder.literal(1)).where(builder.like(builder.lower(root.get(column.name())), pattern));
            if (!manager.createQuery(query).setParameter(pattern, "%" + name + "%").setMaxResults(1)
                    .getResultList().isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
