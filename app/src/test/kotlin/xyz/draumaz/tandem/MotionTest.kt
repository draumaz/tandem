package xyz.draumaz.tandem

import androidx.activity.BackEventCompat
import org.junit.Assert.*
import org.junit.Test

class MotionTest {
    @Test fun backMovesAwayFromTheGestureEdge() {
        assertEquals(1, edgeDirection(BackEventCompat.EDGE_LEFT))
        assertEquals(-1, edgeDirection(BackEventCompat.EDGE_RIGHT))
    }

    @Test fun hapticsOnlyForCompletedClientActions() {
        val start = State(Phase.CALLING)
        val joining = State(Phase.JOINING)
        val connected = State(Phase.CONNECTED)
        assertNull(connectionFeedback(start, joining, true))
        assertNull(connectionFeedback(connected, connected, true))
        assertNull(connectionFeedback(State(), State(Phase.ERROR), true))
        assertNull(connectionFeedback(start, connected, false))
        assertEquals(Feedback.SUCCESS, connectionFeedback(joining, connected, true))
        assertEquals(Feedback.SUCCESS, connectionFeedback(State(Phase.STOPPING), State(), true))
        assertEquals(Feedback.ERROR, connectionFeedback(joining, State(Phase.LOCAL), true))
        assertEquals(Feedback.ERROR, connectionFeedback(start, State(Phase.ERROR), true))
    }
}
