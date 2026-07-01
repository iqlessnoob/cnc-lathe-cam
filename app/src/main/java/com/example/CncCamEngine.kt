package com.example

import kotlin.math.PI

data class ProfilePoint(
    val id: String,
    val z: Double, // Z coordinate (negative values, distance from face)
    val diameter: Double // X coordinate in diameter programming
)

enum class GCodeType {
    G00, // Rapid Positioning (Yellow/Orange)
    G01  // Linear Feed Cut (Cyan)
}

data class GCodeMove(
    val type: GCodeType,
    val z: Double,
    val x: Double, // Diameter programming
    val gcode: String,
    val description: String = ""
)

sealed class ProfileSegment {
    abstract val id: String
    abstract val label: String

    data class Start(override val id: String, val diameter: Double) : ProfileSegment() {
        override val label: String get() = "Start Base (Ø${String.format("%.1f", diameter)} mm)"
    }
    data class Horizontal(override val id: String, val length: Double) : ProfileSegment() {
        override val label: String get() = "Horizontal Line (Length: ${String.format("%.1f", length)} mm)"
    }
    data class Vertical(override val id: String, val depth: Double, val isOutward: Boolean) : ProfileSegment() {
        override val label: String get() = "Vertical Line (${if (isOutward) "Outward" else "Inward"}, Depth: ${String.format("%.1f", depth)} mm)"
    }
    data class Inclined(override val id: String, val length: Double, val angle: Double, val isOutward: Boolean) : ProfileSegment() {
        override val label: String get() = "Inclined Line (Len: ${String.format("%.1f", length)} mm, Ang: ${String.format("%.1f", angle)}°)"
    }
    data class Arc(override val id: String, val radius: Double, val sweepAngle: Double, val isOutward: Boolean, val isConvex: Boolean) : ProfileSegment() {
        override val label: String get() = "Arc (${if (isConvex) "Convex" else "Concave"}, Rad: ${String.format("%.1f", radius)} mm, Sweep: ${String.format("%.1f", sweepAngle)}°)"
    }
}

object CncCamEngine {

    // Presets for CNC Lathe profiles
    val presets = mapOf(
        "Stepped Shaft" to listOf(
            ProfilePoint("1", 0.0, 20.0),
            ProfilePoint("2", -20.0, 20.0),
            ProfilePoint("3", -20.0, 35.0),
            ProfilePoint("4", -50.0, 35.0),
            ProfilePoint("5", -50.0, 48.0),
            ProfilePoint("6", -80.0, 48.0)
        ),
        "Taper Shaft" to listOf(
            ProfilePoint("1", 0.0, 16.0),
            ProfilePoint("2", -30.0, 32.0),
            ProfilePoint("3", -60.0, 45.0),
            ProfilePoint("4", -80.0, 45.0)
        ),
        "Curved Neck" to listOf(
            ProfilePoint("1", 0.0, 24.0),
            ProfilePoint("2", -10.0, 22.0),
            ProfilePoint("3", -20.0, 16.0),
            ProfilePoint("4", -30.0, 14.0),
            ProfilePoint("5", -40.0, 16.0),
            ProfilePoint("6", -50.0, 26.0),
            ProfilePoint("7", -65.0, 42.0),
            ProfilePoint("8", -80.0, 48.0)
        ),
        "Grooved Shaft" to listOf(
            ProfilePoint("1", 0.0, 38.0),
            ProfilePoint("2", -15.0, 38.0),
            ProfilePoint("3", -15.0, 24.0),
            ProfilePoint("4", -30.0, 24.0),
            ProfilePoint("5", -30.0, 38.0),
            ProfilePoint("6", -50.0, 38.0),
            ProfilePoint("7", -55.0, 48.0),
            ProfilePoint("8", -80.0, 48.0)
        )
    )

    /**
     * Compiles a list of segments into an ordered list of ProfilePoints.
     */
    fun compileSegmentsToPoints(segments: List<ProfileSegment>): List<ProfilePoint> {
        val points = mutableListOf<ProfilePoint>()
        if (segments.isEmpty()) return points

        var curZ = 0.0
        var curD = 20.0

        segments.forEach { segment ->
            when (segment) {
                is ProfileSegment.Start -> {
                    curZ = 0.0
                    curD = segment.diameter
                    points.add(ProfilePoint(segment.id, curZ, curD))
                }
                is ProfileSegment.Horizontal -> {
                    curZ -= segment.length
                    points.add(ProfilePoint(segment.id, curZ, curD))
                }
                is ProfileSegment.Vertical -> {
                    val factor = if (segment.isOutward) 1.0 else -1.0
                    curD += 2.0 * segment.depth * factor
                    curD = curD.coerceAtLeast(0.0)
                    points.add(ProfilePoint(segment.id, curZ, curD))
                }
                is ProfileSegment.Inclined -> {
                    val angleRad = Math.toRadians(segment.angle)
                    curZ -= segment.length * Math.cos(angleRad)
                    val factor = if (segment.isOutward) 1.0 else -1.0
                    curD += 2.0 * segment.length * Math.sin(angleRad) * factor
                    curD = curD.coerceAtLeast(0.0)
                    points.add(ProfilePoint(segment.id, curZ, curD))
                }
                is ProfileSegment.Arc -> {
                    val steps = 15
                    val sweepRad = Math.toRadians(segment.sweepAngle)
                    val startZ = curZ
                    val startD = curD
                    val startR = startD / 2.0
                    val factor = if (segment.isOutward) 1.0 else -1.0

                    for (step in 1..steps) {
                        val phi = (step.toDouble() / steps) * sweepRad
                        val zOffset = if (segment.isConvex) {
                            segment.radius * Math.sin(phi)
                        } else {
                            segment.radius * (1.0 - Math.cos(phi))
                        }

                        val rOffset = if (segment.isConvex) {
                            segment.radius * (1.0 - Math.cos(phi))
                        } else {
                            segment.radius * Math.sin(phi)
                        }

                        val intermediateZ = startZ - zOffset
                        val intermediateR = startR + rOffset * factor
                        val intermediateD = (intermediateR * 2.0).coerceAtLeast(0.0)

                        points.add(ProfilePoint("${segment.id}_$step", intermediateZ, intermediateD))
                    }
                    // Final endpoint of the arc updated exactly
                    curZ = startZ - if (segment.isConvex) segment.radius * Math.sin(sweepRad) else segment.radius * (1.0 - Math.cos(sweepRad))
                    val endROffset = if (segment.isConvex) segment.radius * (1.0 - Math.cos(sweepRad)) else segment.radius * Math.sin(sweepRad)
                    curD = ((startR + endROffset * factor) * 2.0).coerceAtLeast(0.0)
                }
            }
        }
        return points
    }

    /**
     * Interpolates the diameter of the profile at any given Z coordinate.
     */
    fun getTargetDiameter(z: Double, points: List<ProfilePoint>): Double {
        if (points.isEmpty()) return 0.0
        if (points.size == 1) return points[0].diameter

        // Sort by Z descending (Z=0 is rightmost, moves left as Z decreases)
        val sorted = points.sortedByDescending { it.z }

        // Bound checks
        if (z >= sorted.first().z) return sorted.first().diameter
        if (z <= sorted.last().z) return sorted.last().diameter

        for (i in 0 until sorted.size - 1) {
            val p1 = sorted[i]
            val p2 = sorted[i + 1]
            if (z <= p1.z && z >= p2.z) {
                if (p2.z == p1.z) return p1.diameter
                val ratio = (z - p1.z) / (p2.z - p1.z)
                return p1.diameter + ratio * (p2.diameter - p1.diameter)
            }
        }
        return sorted.last().diameter
    }

    /**
     * Calculates spindle RPM based on surface speed (Vc m/min) and workpiece diameter (D mm)
     */
    fun calculateRpm(cuttingSpeed: Double, diameter: Double): Int {
        if (diameter <= 0.0) return 0
        return ((cuttingSpeed * 1000.0) / (PI * diameter)).toInt().coerceIn(50, 6000)
    }

    /**
     * Calculates surface cutting speed (Vc m/min) based on spindle RPM and workpiece diameter (D mm)
     */
    fun calculateCuttingSpeed(rpm: Double, diameter: Double): Double {
        return (PI * diameter * rpm) / 1000.0
    }

    /**
     * Generates a fully detailed set of G-Code movements for 2-axis turning.
     */
    fun generateGCode(
        points: List<ProfilePoint>,
        initialDia: Double,
        depthOfCut: Double,
        finishingAllowance: Double,
        rpm: Int,
        feedRate: Double,
        coolant: Boolean,
        toolNumber: String
    ): List<GCodeMove> {
        val moves = mutableListOf<GCodeMove>()
        if (points.isEmpty()) return moves

        val sortedPoints = points.sortedByDescending { it.z }
        val zMin = sortedPoints.last().z
        val maxProfileD = sortedPoints.maxOf { it.diameter }

        // Safety check: ensure initial diameter is larger than or equal to profile max diameter
        val startDiameter = maxOf(initialDia, maxProfileD)

        // 1. Program Header (FANUC format as requested)
        // O0001 (CNC LATHE CAM - GENERATED)
        moves.add(GCodeMove(GCodeType.G00, 2.0, startDiameter + 5.0, "O0001 (CNC LATHE CAM - GENERATED)", "Program Number"))
        // G28 U0 W0
        moves.add(GCodeMove(GCodeType.G00, 2.0, startDiameter + 5.0, "G28 U0 W0", "Return to Machine Home"))
        // G97 S[RPM] M03
        moves.add(GCodeMove(GCodeType.G00, 2.0, startDiameter + 5.0, "G97 S$rpm M03", "Constant Spindle Speed S$rpm RPM, Spindle CW"))
        // T[selected tool]01
        val toolCode = if (toolNumber.startsWith("T")) "${toolNumber}01" else "T${toolNumber}01"
        moves.add(GCodeMove(GCodeType.G00, 2.0, startDiameter + 5.0, toolCode, "Select Tool & Offset"))
        // G00 X[initial diameter + 5] Z2.0
        val approachX = startDiameter + 5.0
        val approachXStr = String.format("%.1f", approachX)
        moves.add(GCodeMove(GCodeType.G00, 2.0, approachX, "G00 X$approachXStr Z2.0", "Rapid to Safe Approach Position"))
        // M08 if coolant ticked
        if (coolant) {
            moves.add(GCodeMove(GCodeType.G00, 2.0, approachX, "M08", "Flood Coolant ON"))
        }

        // 2. Roughing passes (Longitudinal Turning)
        var currentCutD = startDiameter - 2.0 * depthOfCut
        val finishTargetDMin = sortedPoints.minOf { it.diameter }
        val roughingLimitD = finishTargetDMin + 2.0 * finishingAllowance

        var passCount = 1
        while (currentCutD >= roughingLimitD) {
            // Trace the workpiece cylinder from right to left (from Z=2.0 down to zMin)
            // Stop when we intersect the (profile + finishing allowance)
            var zEndCut = 2.0
            var zCurrent = 2.0
            val step = -0.1 // Tracing step (mm)
            
            while (zCurrent >= zMin) {
                val targetDAtZ = getTargetDiameter(zCurrent, sortedPoints)
                val roughTargetDAtZ = targetDAtZ + 2.0 * finishingAllowance
                if (currentCutD <= roughTargetDAtZ) {
                    zEndCut = zCurrent
                    break
                }
                zCurrent += step
            }
            if (zCurrent < zMin) {
                zEndCut = zMin
            }

            // Only perform roughing if we cut actual material
            if (zEndCut < 1.0) {
                val dStr = String.format("%.1f", currentCutD)
                val zStartStr = "2.0"
                val zEndStr = String.format("%.1f", zEndCut)
                val feedStr = String.format("%.2f", feedRate)
                val dRetractStr = String.format("%.1f", currentCutD + 2.0)
                val zRetractStr = String.format("%.1f", zEndCut + 1.0)

                // Rapid to start of cut at Z=2.0
                moves.add(GCodeMove(GCodeType.G00, 2.0, currentCutD, "G00 X$dStr Z$zStartStr", "Position for Rough Pass $passCount"))
                
                // Feed cut to Z intersection
                moves.add(GCodeMove(GCodeType.G01, zEndCut, currentCutD, "G01 X$dStr Z$zEndStr F$feedStr", "Rough Cut to Z$zEndStr"))
                
                // Feed retract diagonally outward (relieves cutting pressure)
                moves.add(GCodeMove(GCodeType.G01, zEndCut + 1.0, currentCutD + 2.0, "G01 X$dRetractStr Z$zRetractStr", "Retract"))
                
                // Rapid back to safe Z
                moves.add(GCodeMove(GCodeType.G00, 2.0, currentCutD + 2.0, "G00 Z2.0", "Rapid Return"))
                passCount++
            }

            currentCutD -= 2.0 * depthOfCut
        }

        // 3. Finishing Pass
        moves.add(GCodeMove(GCodeType.G00, 2.0, startDiameter + 5.0, "(--- START FINISHING PASS ---)", "Finishing Phase"))
        
        val startD = sortedPoints.first().diameter
        val startDStr = String.format("%.1f", startD)
        
        // Rapid to starting lead-in
        moves.add(GCodeMove(GCodeType.G00, 2.0, startD, "G00 X$startDStr Z2.0", "Position for Finishing Pass"))
        moves.add(GCodeMove(GCodeType.G01, 0.0, startD, "G01 Z0.0 F${String.format("%.2f", feedRate * 0.8)}", "Lead-in to workpiece face"))

        // Feed along the actual profile
        for (i in sortedPoints.indices) {
            val p = sortedPoints[i]
            val dStr = String.format("%.1f", p.diameter)
            val zStr = String.format("%.1f", p.z)
            val comment = if (i == 0) "Face Corner" else if (i == sortedPoints.lastIndex) "Final Shoulder" else "Profile Point $i"
            moves.add(GCodeMove(GCodeType.G01, p.z, p.diameter, "G01 X$dStr Z$zStr", comment))
        }

        // 4. Retract and Program Footer
        // M09 if coolant ticked
        if (coolant) {
            moves.add(GCodeMove(GCodeType.G00, zMin, startDiameter + 15.0, "M09", "Coolant OFF"))
        }
        // G00 X150.0 Z150.0
        moves.add(GCodeMove(GCodeType.G00, 150.0, 150.0, "G00 X150.0 Z150.0", "Rapid to Safe Park Position"))
        // M05
        moves.add(GCodeMove(GCodeType.G00, 150.0, 150.0, "M05", "Spindle STOP"))
        // M30
        moves.add(GCodeMove(GCodeType.G00, 150.0, 150.0, "M30", "Program End"))

        return moves
    }
}
