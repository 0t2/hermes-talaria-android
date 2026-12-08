package me.zerot2.talaria.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class AppAppearanceTest {
    @Test fun aNewInstallWearsTheDefaultAndThePickersShowItFirst() {
        assertEquals(AppAppearance.Airy, AppAppearance.Default)
        assertEquals(AppAppearance.Default, AppAppearance.fromKey(null))
        assertEquals(AppAppearance.Default, AppAppearance.offered.first())
    }

    @Test fun aSavedChoiceIsKept() {
        for (appearance in AppAppearance.offered) assertEquals(appearance, AppAppearance.fromKey(appearance.key))
        assertEquals(AppAppearance.Classic, AppAppearance.fromKey("classic"))
    }

    @Test fun aKeyThatIsNoLongerOfferedResolvesToTheDefault() {
        assertEquals(AppAppearance.Default, AppAppearance.fromKey("gone"))
    }

    @Test fun everyAppearanceIsOffered() {
        assertEquals(AppAppearance.entries.toSet(), AppAppearance.offered.toSet())
    }
}
