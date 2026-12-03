package com.taskpilot.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.containAnyFieldsThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.containAnyMethodsThat;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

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
