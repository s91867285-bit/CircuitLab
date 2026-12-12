package com.circuitlab.app.ui.circuit

import com.circuitlab.app.domain.analysis.CircuitIssue
import com.circuitlab.app.domain.analysis.DiagnosticKind
import com.circuitlab.app.domain.analysis.DiagnosticSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 警示常驻状态（V10 任务B）：没问题绿色对勾常驻（hasFault=false、
 * 无角标），有真故障才变警示+数量角标；文案不提搭建状态。
 */
class CircuitDiagnosticsOverlayTest {

    private fun issue(severity: DiagnosticSeverity) = CircuitIssue(
        kind = DiagnosticKind.SHORT_CIRCUIT,
        severity = severity,
        title = "短路了",
        detail = "电流会太大。",
        solution = "断开开关，检查导线有没有直接连在电源两端。",
        componentIds = listOf("P")
    )

    @Test fun noIssuesShowsResidentOkState() {
        val badge = diagnosticsBadgeState(emptyList())
        assertFalse(badge.hasFault)
        assertEquals(0, badge.count)
        assertNull(badge.worstSeverity)
        assertTrue(badge.description.contains("没发现问题"))
        assertFalse(badge.description.contains("搭建"))
    }

    @Test fun faultsShowWarningWithCountAndWorstSeverity() {
        val badge = diagnosticsBadgeState(
            listOf(
                issue(DiagnosticSeverity.WARNING),
                issue(DiagnosticSeverity.ERROR),
                issue(DiagnosticSeverity.WARNING)
            )
        )
        assertTrue(badge.hasFault)
        assertEquals(3, badge.count)
        assertEquals(DiagnosticSeverity.ERROR, badge.worstSeverity)
        assertTrue(badge.description.contains("3 个问题"))
    }
}
