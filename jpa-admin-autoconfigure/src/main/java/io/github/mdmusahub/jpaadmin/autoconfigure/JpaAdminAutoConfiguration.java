package io.github.mdmusahub.jpaadmin.autoconfigure;

import io.github.mdmusahub.jpaadmin.metadata.AdminEntityRegistry;
import io.github.mdmusahub.jpaadmin.metadata.EntityScanner;
import io.github.mdmusahub.jpaadmin.service.CountService;
import io.github.mdmusahub.jpaadmin.service.CreationDates;
import io.github.mdmusahub.jpaadmin.service.DeleteService;
import io.github.mdmusahub.jpaadmin.service.DetailQueryService;
import io.github.mdmusahub.jpaadmin.service.ExportService;
import io.github.mdmusahub.jpaadmin.service.ExportSettings;
import io.github.mdmusahub.jpaadmin.service.FormQueryService;
import io.github.mdmusahub.jpaadmin.service.ListQueryService;
import io.github.mdmusahub.jpaadmin.service.RecordWriteService;
import io.github.mdmusahub.jpaadmin.service.StatsService;
import io.github.mdmusahub.jpaadmin.service.UploadFiles;
import io.github.mdmusahub.jpaadmin.storage.LocalStorageProvider;
import io.github.mdmusahub.jpaadmin.storage.StorageProvider;
import io.github.mdmusahub.jpaadmin.storage.StorageUploadFiles;
import io.github.mdmusahub.jpaadmin.storage.UploadCleanupQueries;
import io.github.mdmusahub.jpaadmin.storage.UploadCleanupService;
import io.github.mdmusahub.jpaadmin.storage.UploadService;
import io.github.mdmusahub.jpaadmin.storage.UploadTargets;
import io.github.mdmusahub.jpaadmin.storage.UploadTicketService;
import io.github.mdmusahub.jpaadmin.web.BasePath;
import io.github.mdmusahub.jpaadmin.web.ConsoleChromeFactory;
import io.github.mdmusahub.jpaadmin.web.ConsoleController;
import io.github.mdmusahub.jpaadmin.web.ConsoleExceptionResolver;
import io.github.mdmusahub.jpaadmin.web.ConsoleNavigation;
import io.github.mdmusahub.jpaadmin.web.ConsoleSettings;
import io.github.mdmusahub.jpaadmin.web.ConsoleViewFactory;
import io.github.mdmusahub.jpaadmin.web.ConsoleViews;
import io.github.mdmusahub.jpaadmin.web.CsrfTokens;
import io.github.mdmusahub.jpaadmin.web.DashboardCharts;
import io.github.mdmusahub.jpaadmin.web.EntityController;
import io.github.mdmusahub.jpaadmin.web.ExportController;
import io.github.mdmusahub.jpaadmin.web.FileController;
import io.github.mdmusahub.jpaadmin.web.FormController;
import io.github.mdmusahub.jpaadmin.web.PublicFileHandler;
import io.github.mdmusahub.jpaadmin.web.RecordController;
import io.github.mdmusahub.jpaadmin.web.StatsController;
import io.github.mdmusahub.jpaadmin.web.ThemeController;
import io.github.mdmusahub.jpaadmin.web.UploadCleanupController;
import io.github.mdmusahub.jpaadmin.web.UploadController;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.MultipartConfigElement;
import jakarta.servlet.ServletContext;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Registers the console. It is active only in a servlet web application with Spring MVC, JPA, Spring Security and
 * Thymeleaf on the classpath, and only while {@code jpa.admin.enabled} is {@code true} (the default). Otherwise it backs
 * off completely: no properties are bound (so no credentials are demanded), no beans and no routes exist (ARCH-7).
 *
 * <p>Spring Security is a condition, not just a dependency, on purpose: a console without its sign-in chain must
 * never answer. The starter brings both libraries (D-34). JPA is checked by class name, so this module has no JPA
 * dependency of its own. Thymeleaf means the Thymeleaf-Spring library only: the console renders its pages with a private
 * engine ({@link ConsoleThymeleafViews}), so Spring Boot's Thymeleaf auto-configuration is neither needed nor used, and
 * a host's own Thymeleaf or other view technology is neither used nor changed (D-40). Bean names start with {@code jpaAdmin} (ARCH-8). The controllers and the assets handler are
 * replaceable ({@code @ConditionalOnMissingBean}); the base path, the path prefix, the password guard, the transport
 * check and everything in the security configuration are not, because they enforce rules (SEC-4, SEC-7, SEC-8, SEC-14).
 *
 * <p>Ordered after Spring Boot's own web security auto-configuration (when the host has it), so Boot decides about its
 * default chain before the console's chain exists. A host that relies on that default keeps it (D-35).
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
        // Boot 4 moved the technology auto-configurations into per-technology modules (D-30). The entity manager
        // factory must be defined before the console asks whether there is one.
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration"})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(value = WebMvcConfigurer.class, name = {
        "jakarta.persistence.EntityManager",
        "org.springframework.security.web.SecurityFilterChain",
        "org.springframework.security.config.annotation.web.builders.HttpSecurity",
        "org.thymeleaf.spring6.SpringTemplateEngine"})
@ConditionalOnProperty(prefix = JpaAdminProperties.PREFIX, name = "enabled", havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(JpaAdminProperties.class)
@Import({JpaAdminSecurityConfiguration.class, JpaAdminStandaloneSecurityConfiguration.class})
public class JpaAdminAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(JpaAdminAutoConfiguration.class);

    /** Named, not referenced as a class, so the condition reads the same whether or not JPA is on the classpath. */
    private static final String ENTITY_MANAGER_FACTORY = "jakarta.persistence.EntityManagerFactory";

    /**
     * The one entity manager factory the console reads, or {@code null} when the host has several and marks none
     * as primary. It never throws: a console that cannot tell which data it would be showing shows none, and the
     * host application starts as usual (SEC-4).
     */
    private static EntityManagerFactory consoleEntityManagerFactory(ObjectProvider<EntityManagerFactory> factories) {
        EntityManagerFactory factory = factories.getIfUnique();
        if (factory == null && factories.stream().findAny().isPresent()) {
            log.warn("The JPA Admin console found more than one EntityManagerFactory and none of them is the "
                    + "primary one, so it cannot tell which data it would be showing. It lists no entities. Mark "
                    + "one factory as @Primary to use the console.");
        }
        return factory;
    }

    /** The validated console path. Created from the properties, so the properties are checked before it exists. */
    @Bean
    BasePath jpaAdminBasePath(JpaAdminProperties properties) {
        return BasePath.of(properties.getPath());
    }

    /**
     * The production password check. {@code @Lazy(false)} keeps it eager even when the host runs with
     * {@code spring.main.lazy-initialization=true}; nothing else injects it, so a lazy bean would never run and the
     * credential checks would be skipped silently.
     */
    @Bean
    @Lazy(false)
    JpaAdminPasswordGuard jpaAdminPasswordGuard(JpaAdminProperties properties, Environment environment) {
        return new JpaAdminPasswordGuard(properties, environment);
    }

    /** The plain-HTTP warning under the {@code prod} profile (SEC-8). Eager for the same reason as the guard. */
    @Bean
    @Lazy(false)
    JpaAdminTransportCheck jpaAdminTransportCheck(BasePath basePath, Environment environment) {
        return new JpaAdminTransportCheck(basePath, environment);
    }

    /** Adds the base path in front of console controllers only. Not replaceable (SEC-4). */
    @Bean
    JpaAdminPathPrefixConfigurer jpaAdminPathPrefixConfigurer(BasePath basePath) {
        return new JpaAdminPathPrefixConfigurer(basePath);
    }

    /** Serves {@code {path}/assets/**} from the console's own asset folder and from nowhere else. */
    @Bean
    @ConditionalOnMissingBean
    JpaAdminAssetsConfigurer jpaAdminAssetsConfigurer(BasePath basePath) {
        return new JpaAdminAssetsConfigurer(basePath);
    }

    /** The few values the pages need from the properties. Checks the colour once more (SEC-15). */
    @Bean
    ConsoleSettings jpaAdminSettings(JpaAdminProperties properties) {
        return new ConsoleSettings(properties.getTitle(), properties.getPrimaryColor());
    }

    /**
     * The entity metadata, read once from the metamodel of the host's entity manager factory (ARCH-1). Only when
     * there is such a factory (ARCH-7). When the host has several and marks none as primary, the console cannot
     * know which data it would be showing, so it registers no entity, says so once in the log, and leaves the
     * host's startup alone.
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    AdminEntityRegistry jpaAdminEntityRegistry(ObjectProvider<EntityManagerFactory> factories,
                                               JpaAdminProperties properties) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? AdminEntityRegistry.empty()
                : EntityScanner.scan(factory.getMetamodel(), properties.discoverySettings());
    }

    /**
     * Where uploaded files live. The local provider unless the host defines its own {@link StorageProvider} (UPL-10). It serves
     * the storages of {@code jpa.admin.storage.*} and creates no folder until the startup check asks for one.
     */
    @Bean
    @ConditionalOnMissingBean(StorageProvider.class)
    StorageProvider jpaAdminStorageProvider(JpaAdminProperties properties, BasePath basePath,
                                            ObjectProvider<ServletContext> servletContext, ObjectProvider<Clock> clocks) {
        return new LocalStorageProvider(properties.storageSettings(), basePath.link("/files"),
                webRoots(servletContext.getIfAvailable()), new SecureRandom(), clocks.getIfAvailable(Clock::systemUTC));
    }

    /**
     * The folders a web server may serve files from: the servlet context's own folder, and the places a build tool puts static
     * resources. A storage inside one is refused at startup (UPL-4). A folder that holds the working directory is ignored: it
     * would make every relative storage path "inside the web root", and no real web root contains the application's own working
     * directory.
     */
    private static List<Path> webRoots(ServletContext context) {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        List<Path> roots = new ArrayList<>();
        if (context != null) {
            String real = null;
            try {
                real = context.getRealPath("/");
            } catch (RuntimeException ignored) {
                // A container that cannot map the context to a folder has no web root to protect.
            }
            if (real != null && !real.isBlank()) {
                roots.add(Path.of(real).toAbsolutePath().normalize());
            }
        }
        for (String relative : List.of("src/main/resources", "src/main/webapp", "target/classes", "build/resources",
                "build/classes")) {
            roots.add(workingDirectory.resolve(relative).normalize());
        }
        roots.removeIf(root -> workingDirectory.startsWith(root));
        return roots;
    }

    /**
     * Checks the upload declarations and the storages once at startup (UPL-8). Only when the console has entities. Eager, because
     * nothing injects it.
     */
    @Bean
    @Lazy(false)
    @ConditionalOnBean(AdminEntityRegistry.class)
    JpaAdminUploadCheck jpaAdminUploadCheck(AdminEntityRegistry registry, JpaAdminProperties properties,
                                            StorageProvider provider, ObjectProvider<MultipartConfigElement> multipart) {
        return new JpaAdminUploadCheck(registry, properties, provider, multipart.getIfAvailable());
    }

    /**
     * Checks the annotations of Phase 13 once at startup (D-120 to D-122): {@code @AdminBadge}, {@code @AdminLookup} and the plural
     * of {@code @AdminResource}. A wrong one stops startup with one report that names every offending entity and field. Only when
     * the console has entities. Eager, because nothing injects it (a lazy bean would never run).
     */
    @Bean
    @Lazy(false)
    @ConditionalOnBean(AdminEntityRegistry.class)
    JpaAdminAnnotationCheck jpaAdminAnnotationCheck(AdminEntityRegistry registry) {
        return new JpaAdminAnnotationCheck(registry);
    }

    /**
     * The upload fields of the console, resolved once against the configured storages (ARCH-1). Empty when the host has no entity
     * manager factory or no upload field. Not replaceable: it is a rule (UPL-8), not a choice.
     */
    @Bean
    UploadTargets jpaAdminUploadTargets(ObjectProvider<AdminEntityRegistry> registries, JpaAdminProperties properties) {
        AdminEntityRegistry registry = registries.getIfAvailable(AdminEntityRegistry::empty);
        return UploadTargets.of(registry, properties.storageSettings());
    }

    /**
     * Issues and checks the upload tickets. The key is {@code jpa.admin.upload.signing-key}, else 32 random bytes made now, so a
     * restart invalidates every open form's tickets (the startup check warns about that). Not replaceable (UPL-2a).
     */
    @Bean
    UploadTicketService jpaAdminUploadTickets(JpaAdminProperties properties, ObjectProvider<Clock> clocks) {
        Clock clock = clocks.getIfAvailable(Clock::systemUTC);
        String key = properties.signingKey();
        return key == null ? UploadTicketService.withRandomKey(clock) : UploadTicketService.withKey(key, clock);
    }

/**
 * What the lists, pages and forms know about uploaded files (Phase 9b): which fields are upload inputs, a fresh ticket for
 * each, which posted addresses a field may keep, and how a stored address is shown. Not replaceable: it holds the rule that
 * only the field's own storage's addresses are ever stored (D-97).
 */
@Bean
UploadFiles jpaAdminUploadFiles(UploadTargets targets, UploadTicketService tickets, StorageProvider provider) {
    return new StorageUploadFiles(targets, tickets, provider);
}

/** Checks and stores uploads. Not replaceable: it holds the file checks (UPL-1, UPL-2, UPL-5). */
    @Bean
    UploadService jpaAdminUploadService(UploadTargets targets, UploadTicketService tickets, StorageProvider provider) {
        return new UploadService(targets, tickets, provider);
    }

    /**
     * The record counts. The entity manager is Spring's shared, transaction-aware one, so the service's
     * {@code @Transactional(readOnly = true)} really opens a read-only transaction (ARCH-5) and the console never
     * holds a persistence context of its own between requests.
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    CountService jpaAdminCountService(ObjectProvider<EntityManagerFactory> factories, ObjectProvider<Clock> clocks) {
        Clock clock = clocks.getIfAvailable(Clock::systemUTC);
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? CountService.unavailable(clock)
                : CountService.over(SharedEntityManagerCreator.createSharedEntityManager(factory), clock);
    }

    /**
     * The list pages' query service. Same entity manager as the counts: Spring's shared, transaction-aware one, so the
     * service's {@code @Transactional(readOnly = true)} is a real read-only transaction (ARCH-5) and nothing is kept
     * between requests. It reads records only through the metadata, never an entity (ARCH-3).
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    ListQueryService jpaAdminListQueryService(ObjectProvider<EntityManagerFactory> factories,
                                              ObjectProvider<AdminEntityRegistry> registries,
                                              ObjectProvider<UploadFiles> uploads, JpaAdminProperties properties) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? ListQueryService.unavailable()
                : ListQueryService.over(SharedEntityManagerCreator.createSharedEntityManager(factory),
                        registries.getIfAvailable(AdminEntityRegistry::empty), uploads.getIfAvailable(UploadFiles::none),
                        properties.pageSize());
    }

    /**
     * The detail page's query service. Same entity manager as the list: Spring's shared, transaction-aware one, so the
     * service's {@code @Transactional(readOnly = true)} is a real read-only transaction (ARCH-5). Without a factory it finds
     * nothing, so every record is the console's 404.
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    DetailQueryService jpaAdminDetailQueryService(ObjectProvider<EntityManagerFactory> factories,
                                                  ObjectProvider<AdminEntityRegistry> registries,
                                                  ObjectProvider<UploadFiles> uploads) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? DetailQueryService.unavailable()
                : DetailQueryService.over(SharedEntityManagerCreator.createSharedEntityManager(factory),
                        registries.getIfAvailable(AdminEntityRegistry::empty), uploads.getIfAvailable(UploadFiles::none));
    }

    /**
     * The only writer: delete and bulk delete. {@code @Transactional} (not read-only), so a foreign key failure rolls the
     * whole batch back (ARCH-5). The flags of {@code @AdminResource} are checked inside the service (SEC-11).
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    DeleteService jpaAdminDeleteService(ObjectProvider<EntityManagerFactory> factories,
                                        ObjectProvider<AdminEntityRegistry> registries) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? DeleteService.unavailable()
                : DeleteService.over(SharedEntityManagerCreator.createSharedEntityManager(factory),
                        registries.getIfAvailable(AdminEntityRegistry::empty));
    }

    /**
     * The create and edit forms' read side: the fields, the choices and the starting values. Same entity manager as the other
     * read services; {@code @Transactional(readOnly = true)} is a real read-only transaction (ARCH-5).
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    FormQueryService jpaAdminFormQueryService(ObjectProvider<EntityManagerFactory> factories,
                                              ObjectProvider<AdminEntityRegistry> registries,
                                              ObjectProvider<UploadFiles> uploads) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? FormQueryService.unavailable()
                : FormQueryService.over(SharedEntityManagerCreator.createSharedEntityManager(factory),
                        registries.getIfAvailable(AdminEntityRegistry::empty), uploads.getIfAvailable(UploadFiles::none));
    }

    /**
     * The writer of creates and updates (with {@link DeleteService}, the only writers). {@code @Transactional}, so a refused
     * record rolls back (ARCH-5). The flags of {@code @AdminResource} are checked inside the service (SEC-11). Bean Validation
     * is whatever the host's persistence provider does at insert and update; the console needs no validator of its own.
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    RecordWriteService jpaAdminRecordWriteService(ObjectProvider<EntityManagerFactory> factories,
                                                  ObjectProvider<AdminEntityRegistry> registries,
                                                  ObjectProvider<UploadFiles> uploads) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? RecordWriteService.unavailable()
                : RecordWriteService.over(SharedEntityManagerCreator.createSharedEntityManager(factory),
                        registries.getIfAvailable(AdminEntityRegistry::empty), uploads.getIfAvailable(UploadFiles::none));
    }

    /**
     * The sidebar and the dashboard. Without JPA, or without an entity manager factory, the console still works:
     * it then has no entities, and the pages say so.
     */
    @Bean
    ConsoleNavigation jpaAdminNavigation(ObjectProvider<AdminEntityRegistry> registries,
                                         ObjectProvider<CountService> counts, JpaAdminProperties properties) {
        AdminEntityRegistry registry = registries.getIfAvailable(AdminEntityRegistry::empty);
        CountService service = counts.getIfAvailable(() -> CountService.unavailable(Clock.systemUTC()));
        return new ConsoleNavigation(registry, service, properties.isExportEnabled());
    }

    /** What the three {@code jpa.admin.export-*} properties say, checked at startup (D-107). Not replaceable. */
    @Bean
    ExportSettings jpaAdminExportSettings(JpaAdminProperties properties) {
        return properties.exportSettings();
    }

    /**
     * The CSV export (Phase 11). It reads through the list's query service, a transactional proxy, so every page is a real
     * read-only transaction of its own (ARCH-5), and it takes its date from the host's {@code Clock} or else the system
     * clock. The switches of SEC-11 are checked inside it, not only by the page. Without an entity manager factory it offers
     * nothing.
     */
    @Bean
    @ConditionalOnMissingBean
    ExportService jpaAdminExportService(ObjectProvider<ListQueryService> lists, ObjectProvider<AdminEntityRegistry> registries,
                                        ExportSettings settings, ObjectProvider<Clock> clocks) {
        ListQueryService service = lists.getIfAvailable();
        return service == null ? ExportService.none()
                : ExportService.over(service, registries.getIfAvailable(AdminEntityRegistry::empty), settings,
                        clocks.getIfAvailable(Clock::systemDefaultZone));
    }

    /** {@code GET {path}/{entity}/export.csv}: the CSV file of a list. */
    @Bean
    @ConditionalOnMissingBean
    ExportController jpaAdminExportController(ConsoleNavigation navigation, ObjectProvider<ListQueryService> lists,
                                              ExportService exports) {
        return new ExportController(navigation, lists.getIfAvailable(ListQueryService::unavailable), exports);
    }

    @Bean
    ConsoleChromeFactory jpaAdminChromeFactory(BasePath basePath, ConsoleSettings settings, CsrfTokens csrfTokens,
                                               ConsoleNavigation navigation) {
        return new ConsoleChromeFactory(basePath, settings, csrfTokens, navigation);
    }

    /**
     * The console's own Thymeleaf (D-40). The bean has the console's type, not a Thymeleaf or Spring MVC one: the template
     * engine and the view resolver inside are private and are not beans, because the host's Thymeleaf auto-configuration
     * would pick them up. Not replaceable.
     */
    @Bean
    ConsoleViewFactory jpaAdminViewFactory(ApplicationContext context) {
        return new ConsoleThymeleafViews(context);
    }

    /** Builds every page with a ready-made view, so no view resolver of the host is asked about a console page. */
    @Bean
    ConsoleViews jpaAdminViews(ConsoleViewFactory viewFactory) {
        return new ConsoleViews(viewFactory);
    }

    /**
     * The chart's reader (Phase 10): one Criteria query per chart entity that selects only the creation column. Spring's
     * shared, transaction-aware entity manager, so the reader's {@code @Transactional(readOnly = true)} method is a real
     * read-only transaction of its own for every entity (ARCH-5) and one failing table cannot spoil the next read.
     */
    @Bean
    @ConditionalOnBean(type = ENTITY_MANAGER_FACTORY)
    @ConditionalOnMissingBean
    CreationDates jpaAdminCreationDates(ObjectProvider<EntityManagerFactory> factories) {
        EntityManagerFactory factory = consoleEntityManagerFactory(factories);
        return factory == null ? CreationDates.unavailable()
                : CreationDates.over(SharedEntityManagerCreator.createSharedEntityManager(factory));
    }

    /**
     * The "Records created" chart's statistics, with the host's {@code Clock} when it has one and the system clock (so the
     * server's default zone) when it has not. Always there, so the dashboard and the JSON endpoint share one cache: without
     * JPA it simply has no chart entity.
     */
    @Bean
    @ConditionalOnMissingBean
    StatsService jpaAdminStatsService(ObjectProvider<CreationDates> dates, ObjectProvider<AdminEntityRegistry> registries,
                                      ObjectProvider<Clock> clocks) {
        Clock clock = clocks.getIfAvailable(Clock::systemDefaultZone);
        AdminEntityRegistry registry = registries.getIfAvailable(AdminEntityRegistry::empty);
        CreationDates reader = dates.getIfAvailable();
        return reader == null ? StatsService.unavailable(registry, clock) : StatsService.over(reader, registry, clock);
    }

    /** The dashboard's chart card: range links, geometry and the entities left out. */
    @Bean
    @ConditionalOnMissingBean
    DashboardCharts jpaAdminDashboardCharts(BasePath basePath, StatsService stats) {
        return new DashboardCharts(basePath, stats);
    }

    /** {@code GET {path}/api/stats}: the chart's data as JSON. */
    @Bean
    @ConditionalOnMissingBean
    StatsController jpaAdminStatsController(StatsService stats) {
        return new StatsController(stats);
    }

    /** The dashboard, the sign-in page and the "access denied" page. */
    @Bean
    @ConditionalOnMissingBean
    ConsoleController jpaAdminConsoleController(ConsoleChromeFactory chromeFactory, ConsoleViews views,
                                                ConsoleSettings settings, BasePath basePath,
                                                ConsoleNavigation navigation, DashboardCharts charts) {
        return new ConsoleController(chromeFactory, views, settings, basePath, navigation, charts);
    }

    /** One entity's list page at {@code {path}/{entity}}. */
    @Bean
    @ConditionalOnMissingBean
    EntityController jpaAdminEntityController(ConsoleChromeFactory chromeFactory, ConsoleViews views,
                                              ConsoleNavigation navigation, ObjectProvider<ListQueryService> lists,
                                              BasePath basePath, ExportService exports) {
        return new EntityController(chromeFactory, views, navigation,
                lists.getIfAvailable(ListQueryService::unavailable), basePath, exports);
    }

    /**
     * One record's routes at {@code {path}/{entity}/{id}}: the detail page, delete and bulk delete.
     * Without an entity manager factory the services find nothing, so every record is the console's 404.
     */
    @Bean
    @ConditionalOnMissingBean
    RecordController jpaAdminRecordController(ConsoleChromeFactory chromeFactory, ConsoleViews views,
                                              ConsoleNavigation navigation, ObjectProvider<ListQueryService> lists,
                                              ObjectProvider<DetailQueryService> details,
                                              ObjectProvider<DeleteService> deletes, BasePath basePath) {
        return new RecordController(chromeFactory, views, navigation, lists.getIfAvailable(ListQueryService::unavailable),
                details.getIfAvailable(DetailQueryService::unavailable),
                deletes.getIfAvailable(DeleteService::unavailable), basePath);
    }

    /**
     * The create and edit forms at {@code {path}/{entity}/new}, {@code {path}/{entity}/{id}/edit} and their POSTs, and the
     * duplicate form. Without an entity manager factory the services find nothing, so every form is the console's 404.
     */
    @Bean
    @ConditionalOnMissingBean
    FormController jpaAdminFormController(ConsoleChromeFactory chromeFactory, ConsoleViews views,
                                          ConsoleNavigation navigation, ObjectProvider<FormQueryService> forms,
                                          ObjectProvider<DetailQueryService> details,
                                          ObjectProvider<RecordWriteService> writes, BasePath basePath,
                                          ObjectProvider<UploadFiles> uploads) {
        return new FormController(chromeFactory, views, navigation, forms.getIfAvailable(FormQueryService::unavailable),
                details.getIfAvailable(DetailQueryService::unavailable),
                writes.getIfAvailable(RecordWriteService::unavailable), basePath, uploads.getIfAvailable(UploadFiles::none));
    }

    @Bean
    UploadCleanupQueries jpaAdminUploadCleanupQueries(ObjectProvider<EntityManagerFactory> factories,
                                                      ObjectProvider<AdminEntityRegistry> registries,
                                                      UploadTargets targets) {
        EntityManagerFactory factory = targets.isEmpty() ? null : consoleEntityManagerFactory(factories);
        return new UploadCleanupQueries(factory == null ? null : SharedEntityManagerCreator.createSharedEntityManager(factory),
                registries.getIfAvailable(AdminEntityRegistry::empty));
    }

    @Bean(destroyMethod = "close")
    UploadCleanupService jpaAdminUploadCleanupService(StorageProvider provider, UploadTargets targets,
                                                      UploadCleanupQueries queries, ObjectProvider<Clock> clocks, BasePath base) {
        return new UploadCleanupService(provider, targets, queries, clocks.getIfAvailable(Clock::systemUTC), base.value());
    }

    @Bean
    @ConditionalOnMissingBean
    UploadCleanupController jpaAdminUploadCleanupController(UploadCleanupService cleanup, ConsoleChromeFactory chrome,
                                                            ConsoleViews views, BasePath base) {
        return new UploadCleanupController(cleanup, chrome, views, base);
    }

    /** {@code POST {path}/uploads}: takes one file for one upload field. */
    @Bean
    @ConditionalOnMissingBean
    UploadController jpaAdminUploadController(UploadService uploads, ConsoleChromeFactory chromeFactory, ConsoleViews views,
                                              BasePath basePath) {
        return new UploadController(uploads, chromeFactory, views, basePath);
    }

    /** {@code GET {path}/files/**}: serves a stored file to the signed-in admin (UPL-6, UPL-7). */
    @Bean
    @ConditionalOnMissingBean
    FileController jpaAdminFileController(StorageProvider provider, BasePath basePath) {
        return new FileController(provider, basePath);
    }

    /**
     * The public path of a storage (UPL-7): its files are also served, without a session, at the path it names. Registered only
     * when some storage has a {@code public-path}; with none, the console adds nothing outside its own path (SEC-4). It comes
     * after the host's controllers and before its static resources, so a host route at the same path keeps working.
     */
    @Bean
    @Conditional(PublicPathConfigured.class)
    SimpleUrlHandlerMapping jpaAdminPublicFilesMapping(JpaAdminProperties properties, StorageProvider provider) {
        Map<String, Object> routes = new LinkedHashMap<>();
        properties.storageSettings().forEach((name, storage) -> {
            if (storage.publicPath() != null && storage.supportedType()) {
                routes.put(storage.publicPath() + "/**", new PublicFileHandler(name, storage.publicPath(), provider));
            }
        });
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping(routes, Ordered.LOWEST_PRECEDENCE - 100);
        mapping.setPatternParser(PathPatternParser.defaultInstance);
        return mapping;
    }

    /** {@code {path}/theme.css}: the accent colour as one CSS variable (SEC-15). */
    @Bean
    @ConditionalOnMissingBean
    ThemeController jpaAdminThemeController(ConsoleSettings settings) {
        return new ThemeController(settings);
    }

    /** The console's 404, 405 and 500 pages. Answers "not mine" for every request outside the console path. */
    @Bean
    ConsoleExceptionResolver jpaAdminExceptionResolver(BasePath basePath, ConsoleChromeFactory chromeFactory,
                                                       ConsoleViews views) {
        return new ConsoleExceptionResolver(basePath, chromeFactory, views);
    }
}
