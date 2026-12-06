package com.taskpilot.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.containAnyFieldsThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.containAnyMethodsThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.taskpilot.TaskPilotApplication;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import jakarta.annotation.Resource;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ControllerAdvice;

class ArchitectureTests {

    private static final String ROOT_PACKAGE = "com.taskpilot";

    /** Exact package names: nested packages require developer approval. */
    private static final String[] LAYER_PACKAGES = {
        ROOT_PACKAGE + ".controller",
        ROOT_PACKAGE + ".service",
        ROOT_PACKAGE + ".repository",
        ROOT_PACKAGE + ".domain",
        ROOT_PACKAGE + ".dto",
        ROOT_PACKAGE + ".mapper",
        ROOT_PACKAGE + ".exception"
    };

    // @Inject is referenced by name because its API is only a transitive runtime dependency.
    private static final DescribedPredicate<CanBeAnnotated> INJECTION_ANNOTATION =
            annotatedWith(Autowired.class)
                    .or(annotatedWith(Value.class))
                    .or(annotatedWith(Resource.class))
                    .or(annotatedWith("jakarta.inject.Inject"));

    private static final DescribedPredicate<CanBeAnnotated> TRANSACTIONAL_ANNOTATION =
            annotatedWith(Transactional.class)
                    .or(annotatedWith(jakarta.transaction.Transactional.class));

    /** SK-1 */
    static final ArchRule CLASSES_RESIDE_IN_APPROVED_LOCATIONS = classes()
            .should().be(TaskPilotApplication.class)
            .orShould().resideInAnyPackage(LAYER_PACKAGES)
            .because("classes outside the approved packages would bypass the layer rules");

    /** AR-5 */
    static final ArchRule PACKAGES_ARE_FREE_OF_CYCLES = slices()
            .assignedFrom(new FirstLevelPackages())
            .should().beFreeOfCycles();

    /** AR-6 */
    static final ArchRule FIELDS_ARE_NOT_INJECTED = noClasses()
            .should(ArchCondition.from(containAnyFieldsThat(INJECTION_ANNOTATION)))
            .because("dependencies must be provided through constructor injection");

    /** AR-7 */
    static final ArchRule TRANSACTIONS_ARE_DECLARED_ONLY_IN_SERVICES = noClasses()
            .that().resideOutsideOfPackage(ROOT_PACKAGE + ".service..")
            .should(ArchCondition.from(
                    annotatedWithTransactional().or(containAnyMethodsThat(TRANSACTIONAL_ANNOTATION))))
            .because("transaction boundaries are managed at the service layer");

    /** AR-4 */
    static final ArchRule DOMAIN_DOES_NOT_DEPEND_ON_OTHER_LAYERS = noClasses()
            .that().resideInAPackage(ROOT_PACKAGE + ".domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    ROOT_PACKAGE + ".dto..",
                    ROOT_PACKAGE + ".service..",
                    ROOT_PACKAGE + ".controller..",
                    ROOT_PACKAGE + ".mapper..",
                    ROOT_PACKAGE + ".repository..")
            .because("the domain model must stay independent of the other layers");

    /** AR-8, entity part */
    static final ArchRule PERSISTENT_TYPES_RESIDE_IN_DOMAIN = classes()
            .that().areAnnotatedWith(Entity.class)
            .or().areAnnotatedWith(MappedSuperclass.class)
            .should().resideInAPackage(ROOT_PACKAGE + ".domain..")
            .because("JPA entities belong to the domain layer");

    /** AR-8, repository part */
    static final ArchRule REPOSITORIES_RESIDE_IN_REPOSITORY_PACKAGE = classes()
            .that().areAssignableTo(org.springframework.data.repository.Repository.class)
            .or().areAnnotatedWith(org.springframework.stereotype.Repository.class)
            .should().resideInAPackage(ROOT_PACKAGE + ".repository..")
            .because("data access belongs to the repository layer");

    /** AR-8, controller advice part */
    static final ArchRule CONTROLLER_ADVICE_RESIDES_IN_EXCEPTION_PACKAGE = classes()
            .that().areAnnotatedWith(ControllerAdvice.class)
            .or().areMetaAnnotatedWith(ControllerAdvice.class)
            .should().resideInAPackage(ROOT_PACKAGE + ".exception..")
            .because("centralized exception handling belongs to the exception package");

    /** AR-3 */
    static final ArchRule DTOS_DO_NOT_DEPEND_ON_OTHER_PROJECT_PACKAGES = noClasses()
            .that().resideInAPackage(ROOT_PACKAGE + ".dto..")
            .should().dependOnClassesThat(resideInAPackage(ROOT_PACKAGE + "..")
                    .and(resideOutsideOfPackage(ROOT_PACKAGE + ".dto..")))
            .because("the API contract must stay independent of the other project packages");

    /** AR-1 */
    static final ArchRule LAYERS_ARE_ACCESSED_ONLY_AS_APPROVED = layeredArchitecture()
            .consideringAllDependencies()
            .layer("Controller").definedBy(ROOT_PACKAGE + ".controller..")
            .layer("Service").definedBy(ROOT_PACKAGE + ".service..")
            .layer("Repository").definedBy(ROOT_PACKAGE + ".repository..")
            .layer("Mapper").definedBy(ROOT_PACKAGE + ".mapper..")
            .layer("Domain").definedBy(ROOT_PACKAGE + ".domain..")
            .layer("Dto").definedBy(ROOT_PACKAGE + ".dto..")
            .layer("Exception").definedBy(ROOT_PACKAGE + ".exception..")
            .whereLayer("Controller").mayNotBeAccessedByAnyLayer()
            .whereLayer("Service").mayOnlyBeAccessedByLayers("Controller")
            .whereLayer("Repository").mayOnlyBeAccessedByLayers("Service")
            .whereLayer("Mapper").mayOnlyBeAccessedByLayers("Service")
            .whereLayer("Domain").mayOnlyBeAccessedByLayers("Service", "Repository", "Mapper")
            .whereLayer("Dto").mayOnlyBeAccessedByLayers("Controller", "Service", "Mapper")
            .whereLayer("Exception").mayOnlyBeAccessedByLayers("Service", "Controller")
            .because("each layer may only be used by the layers above it");

    /** AR-2, including direct persistence, Spring Data and JDBC access */
    static final ArchRule CONTROLLERS_USE_ONLY_SERVICES_AND_DTOS = noClasses()
            .that().resideInAPackage(ROOT_PACKAGE + ".controller..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    ROOT_PACKAGE + ".domain..",
                    ROOT_PACKAGE + ".repository..",
                    ROOT_PACKAGE + ".mapper..",
                    "jakarta.persistence..",
                    "org.springframework.data..",
                    "org.springframework.jdbc..")
            .because("controllers delegate to services, exchange only DTOs and never access data directly");

    /** AR-8, controller part */
    static final ArchRule CONTROLLERS_RESIDE_IN_CONTROLLER_PACKAGE = classes()
            .that().areAnnotatedWith(Controller.class)
            .or().areMetaAnnotatedWith(Controller.class)
            .should().resideInAPackage(ROOT_PACKAGE + ".controller..")
            .because("HTTP endpoints belong to the controller layer");

    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT_PACKAGE);

    @Test
    void classesResideInApprovedLocations() {
        CLASSES_RESIDE_IN_APPROVED_LOCATIONS.check(PRODUCTION_CLASSES);
    }

    @Test
    void packagesAreFreeOfCycles() {
        PACKAGES_ARE_FREE_OF_CYCLES.check(PRODUCTION_CLASSES);
    }

    @Test
    void fieldsAreNotInjected() {
        FIELDS_ARE_NOT_INJECTED.check(PRODUCTION_CLASSES);
    }

    @Test
    void transactionsAreDeclaredOnlyInServices() {
        TRANSACTIONS_ARE_DECLARED_ONLY_IN_SERVICES.check(PRODUCTION_CLASSES);
    }

    @Test
    void domainDoesNotDependOnOtherLayers() {
        DOMAIN_DOES_NOT_DEPEND_ON_OTHER_LAYERS.check(PRODUCTION_CLASSES);
    }

    @Test
    void persistentTypesResideInDomain() {
        PERSISTENT_TYPES_RESIDE_IN_DOMAIN.check(PRODUCTION_CLASSES);
    }

    @Test
    void repositoriesResideInRepositoryPackage() {
        REPOSITORIES_RESIDE_IN_REPOSITORY_PACKAGE.check(PRODUCTION_CLASSES);
    }

    @Test
    void controllerAdviceResidesInExceptionPackage() {
        CONTROLLER_ADVICE_RESIDES_IN_EXCEPTION_PACKAGE.check(PRODUCTION_CLASSES);
    }

    @Test
    void dtosDoNotDependOnOtherProjectPackages() {
        DTOS_DO_NOT_DEPEND_ON_OTHER_PROJECT_PACKAGES.check(PRODUCTION_CLASSES);
    }

    @Test
    void layersAreAccessedOnlyAsApproved() {
        LAYERS_ARE_ACCESSED_ONLY_AS_APPROVED.check(PRODUCTION_CLASSES);
    }

    @Test
    void controllersUseOnlyServicesAndDtos() {
        CONTROLLERS_USE_ONLY_SERVICES_AND_DTOS.check(PRODUCTION_CLASSES);
    }

    @Test
    void controllersResideInControllerPackage() {
        CONTROLLERS_RESIDE_IN_CONTROLLER_PACKAGE.check(PRODUCTION_CLASSES);
    }

    private static DescribedPredicate<JavaClass> annotatedWithTransactional() {
        return TRANSACTIONAL_ANNOTATION.forSubtype();
    }

    /** Groups classes by first-level subpackage; the root package is a group of its own. */
    private static final class FirstLevelPackages implements SliceAssignment {

        @Override
        public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
            String packageName = javaClass.getPackageName();
            if (packageName.equals(ROOT_PACKAGE)) {
                return SliceIdentifier.of("(root)");
            }
            if (packageName.startsWith(ROOT_PACKAGE + ".")) {
                return SliceIdentifier.of(packageName.substring(ROOT_PACKAGE.length() + 1).split("\\.")[0]);
            }
            return SliceIdentifier.ignore();
        }

        @Override
        public String getDescription() {
            return "first-level packages of " + ROOT_PACKAGE;
        }
    }
}
