package ac.mdiq.podcini.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow

/** Database snapshots must not trigger deep entity comparisons on the UI thread. */
@Composable
fun <T> Flow<T>.collectRealmStateWithLifecycle(initialValue: T): State<T> {
    val state = remember(this) { mutableStateOf(initialValue, referentialEqualityPolicy()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(this, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            collect { state.value = it }
        }
    }
    return state
}

/** Effect keys for database snapshots compare identity without reading entity fields. */
internal class ReferenceKey(private val value: Any?) {
    override fun equals(other: Any?): Boolean = other is ReferenceKey && value === other.value
    override fun hashCode(): Int = System.identityHashCode(value)
}
