package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sqrt

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      MyApplicationTheme {
        Scaffold(
          modifier = Modifier.fillMaxSize()
        ) { innerPadding ->
          CncCamAppScreen(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding)
          )
        }
      }
    }
  }
}

@Composable
fun CncCamAppScreen(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val focusManager = LocalFocusManager.current
  val keyboardController = LocalSoftwareKeyboardController.current

  // 1. Core Profile States
  var useSegmentProfile by remember { mutableStateOf(true) }
  var segments by remember { mutableStateOf<List<ProfileSegment>>(
    listOf(
      ProfileSegment.Start("start", 20.0),
      ProfileSegment.Horizontal("seg1", 15.0),
      ProfileSegment.Vertical("seg2", 8.0, isOutward = true),
      ProfileSegment.Horizontal("seg3", 25.0),
      ProfileSegment.Arc("seg4", 10.0, 90.0, isOutward = true, isConvex = true),
      ProfileSegment.Horizontal("seg5", 20.0)
    )
  ) }
  var presetProfilePoints by remember { mutableStateOf(CncCamEngine.presets["Stepped Shaft"]!!) }
  val compiledPoints = remember(segments) { CncCamEngine.compileSegmentsToPoints(segments) }
  val profilePoints = if (useSegmentProfile) compiledPoints else presetProfilePoints

  var showToolPicker by remember { mutableStateOf(false) }

  // 2. Numerical String States (Validated at usage)
  var rpmStr by remember { mutableStateOf("1200") }
  var cuttingSpeedStr by remember { mutableStateOf("188.5") }
  var depthOfCutStr by remember { mutableStateOf("1.5") }
  var feedRateStr by remember { mutableStateOf("0.15") }
  var initialDiaStr by remember { mutableStateOf("50.0") }
  var workpieceLengthStr by remember { mutableStateOf("80.0") }
  var finishingAllowanceStr by remember { mutableStateOf("0.20") }
  var toolNumber by remember { mutableStateOf("T01") }
  var coolant by remember { mutableStateOf(true) }

  // Parsing values safely to prevent UI crashes while editing
  val initialDia = initialDiaStr.toDoubleOrNull() ?: 50.0
  val workpieceLength = workpieceLengthStr.toDoubleOrNull() ?: 80.0
  val depthOfCut = depthOfCutStr.toDoubleOrNull() ?: 1.5
  val finishingAllowance = finishingAllowanceStr.toDoubleOrNull() ?: 0.20
  val feedRate = feedRateStr.toDoubleOrNull() ?: 0.15
  val rpm = rpmStr.toIntOrNull() ?: 1200

  // 3. Canvas State (Zoom, Panning)
  var zoom by remember { mutableStateOf(1.0f) }
  var panZ by remember { mutableStateOf(0.0f) }
  var panX by remember { mutableStateOf(0.0f) }
  var hoverPosition by remember { mutableStateOf<Pair<Double, Double>?>(null) }

  // 4. Simulation / Animation States
  var isSimulating by remember { mutableStateOf(false) }
  var currentAnimStep by remember { mutableStateOf(0) }
  var simSpeed by remember { mutableStateOf(1f) }

  // Auto-calculated Feed (mm/min) = Feed Rate (mm/rev) * RPM
  val feedMmMin = (feedRate * rpm).toInt()

  // Dynamic pass calculations based on profile points and initial diameter
  val minProfileDia = if (profilePoints.isNotEmpty()) profilePoints.minOf { it.diameter } else initialDia
  val totalDepthToRemove = ((initialDia - minProfileDia) / 2.0).coerceAtLeast(0.0)
  val totalPassesCount = if (depthOfCut > 0.0) kotlin.math.ceil(totalDepthToRemove / depthOfCut).toInt() else 0

  // Tab Index for Bottom parameters panel
  var selectedTab by remember { mutableStateOf(0) }

  // Recalculates linking RPM <-> Cutting Speed when one changes
  fun onRpmChanged(newRpm: String) {
    rpmStr = newRpm
    val r = newRpm.toDoubleOrNull()
    if (r != null && initialDia > 0.0) {
      val cs = CncCamEngine.calculateCuttingSpeed(r, initialDia)
      cuttingSpeedStr = String.format("%.1f", cs)
    }
  }

  fun onCuttingSpeedChanged(newCs: String) {
    cuttingSpeedStr = newCs
    val cs = newCs.toDoubleOrNull()
    if (cs != null && initialDia > 0.0) {
      val r = CncCamEngine.calculateRpm(cs, initialDia)
      rpmStr = r.toString()
    }
  }

  // Recalculate Cutting speed if initial diameter changes
  LaunchedEffect(initialDiaStr) {
    if (initialDia > 0.0) {
      val r = rpmStr.toDoubleOrNull() ?: 1200.0
      val cs = CncCamEngine.calculateCuttingSpeed(r, initialDia)
      cuttingSpeedStr = String.format("%.1f", cs)
    }
  }

  // 5. Generate Toolpath G-Code dynamically whenever parameters or profile points change
  val gCodeMoves = remember(profilePoints, initialDia, depthOfCut, finishingAllowance, rpm, feedRate, coolant, toolNumber) {
    CncCamEngine.generateGCode(
      points = profilePoints,
      initialDia = initialDia,
      depthOfCut = depthOfCut,
      finishingAllowance = finishingAllowance,
      rpm = rpm,
      feedRate = feedRate,
      coolant = coolant,
      toolNumber = toolNumber
    )
  }

  // Restart or clamp animation index if toolpath changes
  LaunchedEffect(gCodeMoves) {
    if (currentAnimStep >= gCodeMoves.size) {
      currentAnimStep = 0
    }
  }

  // 6. Animation Driver Effect
  LaunchedEffect(isSimulating, currentAnimStep) {
    if (isSimulating && gCodeMoves.isNotEmpty()) {
      while (isSimulating) {
        val baseDelay = 150L
        val currentDelay = (baseDelay / simSpeed).toLong().coerceAtLeast(15L)
        delay(currentDelay)
        if (currentAnimStep < gCodeMoves.lastIndex) {
          currentAnimStep++
        } else {
          isSimulating = false
          Toast.makeText(context, "Turning Simulation Complete", Toast.LENGTH_SHORT).show()
        }
      }
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(IndustrialDarkBg)
  ) {
    // A. HEADER BAR
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(Color(0xFF151515))
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Column {
        Text(
          text = "CNC LATHE 2-AXIS CAM",
          style = TextStyle(
            color = AmberPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.sp
          )
        )
        Text(
          text = "Status: ${if (isSimulating) "MACHINING" else "STANDBY"}",
          style = TextStyle(
            color = if (isSimulating) Color(0xFF00E676) else TextDim,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
          )
        )
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        if (coolant) {
          Icon(
            imageVector = Icons.Default.WaterDrop,
            contentDescription = "Coolant Active",
            tint = ToolPathFeed,
            modifier = Modifier.size(18.dp)
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = "M08",
            style = TextStyle(color = ToolPathFeed, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
          )
        } else {
          Text(
            text = "M09",
            style = TextStyle(color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
          )
        }
      }
    }

    // B. TOP 55% DRAWING CANVAS CONTAINER
    Box(
      modifier = Modifier
        .weight(0.55f)
        .fillMaxWidth()
        .border(1.dp, Color(0xFF222222))
        .background(Color(0xFF0A0A0A))
    ) {
      // Coordinate Transform Helpers
      fun cncToCanvas(z: Double, d: Double, width: Float, height: Float): Offset {
        val originZ = width - 120f + panZ
        val originX = height - 100f + panX
        val pxPerMm = 4.0f * zoom

        val x = originZ + z.toFloat() * pxPerMm
        val y = originX - (d.toFloat() / 2f) * pxPerMm
        return Offset(x, y)
      }

      fun canvasToCnc(offset: Offset, width: Float, height: Float): Pair<Double, Double> {
        val originZ = width - 120f + panZ
        val originX = height - 100f + panX
        val pxPerMm = 4.0f * zoom

        val z = ((offset.x - originZ) / pxPerMm).toDouble()
        val r = ((originX - offset.y) / pxPerMm).toDouble()
        val d = r * 2.0
        return Pair(z, d)
      }

      val textMeasurer = rememberTextMeasurer()
      var activePointId by remember { mutableStateOf<String?>(null) }

      // Canvas element
      Canvas(
        modifier = Modifier
          .fillMaxSize()
          .testTag("cnc_canvas")
          .pointerInput(zoom, panZ, panX, profilePoints, useSegmentProfile) {
            detectTapGestures(
              onDoubleTap = { offset ->
                if (useSegmentProfile) {
                  Toast.makeText(context, "In Segment Mode. Click '+' (top-right of canvas) to draw segments.", Toast.LENGTH_SHORT).show()
                } else {
                  val cnc = canvasToCnc(offset, size.width.toFloat(), size.height.toFloat())
                  val zVal = Math.round(cnc.first * 10.0) / 10.0
                  val dVal = Math.round(cnc.second * 10.0) / 10.0
                  if (zVal in -workpieceLength..0.0 && dVal in 0.0..initialDia) {
                    val newId = System.currentTimeMillis().toString()
                    val newPoint = ProfilePoint(newId, zVal, dVal)
                    presetProfilePoints = (presetProfilePoints + newPoint).sortedByDescending { it.z }
                    Toast.makeText(context, "Point added: Z$zVal X$dVal", Toast.LENGTH_SHORT).show()
                  } else {
                    Toast.makeText(context, "Double-tap within workpiece boundaries to add point", Toast.LENGTH_SHORT).show()
                  }
                }
              },
              onTap = { offset ->
                val cnc = canvasToCnc(offset, size.width.toFloat(), size.height.toFloat())
                hoverPosition = Pair(cnc.first, cnc.second)
              }
            )
          }
          .pointerInput(zoom, panZ, panX, profilePoints, useSegmentProfile) {
            detectDragGestures(
              onDragStart = { offset ->
                if (useSegmentProfile) {
                  activePointId = null
                } else {
                  val touchCnc = canvasToCnc(offset, size.width.toFloat(), size.height.toFloat())
                  val closest = profilePoints.minByOrNull { p ->
                    val dz = p.z - touchCnc.first
                    val dx = p.diameter - touchCnc.second
                    dz * dz + dx * dx
                  }
                  if (closest != null) {
                    val distMm = sqrt((closest.z - touchCnc.first) * (closest.z - touchCnc.first) + (closest.diameter - touchCnc.second) * (closest.diameter - touchCnc.second))
                    // Select point if touch is within 8mm
                    if (distMm < 8.0 / zoom) {
                      activePointId = closest.id
                    } else {
                      activePointId = null
                    }
                  }
                }
              },
              onDrag = { change, dragAmount ->
                change.consume()
                val activeId = activePointId
                if (activeId != null && !useSegmentProfile) {
                  val newCnc = canvasToCnc(change.position, size.width.toFloat(), size.height.toFloat())
                  val zConstrained = newCnc.first.coerceIn(-workpieceLength, 0.0)
                  val dConstrained = newCnc.second.coerceIn(0.0, initialDia)

                  presetProfilePoints = presetProfilePoints.map { p ->
                    if (p.id == activeId) {
                      ProfilePoint(p.id, Math.round(zConstrained * 10.0) / 10.0, Math.round(dConstrained * 10.0) / 10.0)
                    } else {
                      p
                    }
                  }.sortedByDescending { it.z }
                } else {
                  panZ += dragAmount.x
                  panX += dragAmount.y
                }
              },
              onDragEnd = {
                activePointId = null
              }
            )
          }
      ) {
        val w = size.width
        val h = size.height

        // 1. Draw Grid Lines
        val stepSizeMm = 10
        val maxGridLength = maxOf(workpieceLength + 40.0, 150.0).toInt()
        val maxGridHeight = maxOf(initialDia + 20.0, 80.0).toInt()

        // Vertical Lines (Z grid)
        for (z in 0 downTo -maxGridLength step stepSizeMm) {
          val p = cncToCanvas(z.toDouble(), 0.0, w, h)
          drawLine(
            color = Color(0xFF1E1E1E),
            start = Offset(p.x, 0f),
            end = Offset(p.x, h),
            strokeWidth = 1f
          )
          // Labels along the bottom area
          if (p.x in 0f..w) {
            drawText(
              textMeasurer = textMeasurer,
              text = "${z}",
              style = TextStyle(color = Color(0xFF555555), fontSize = 10.sp, fontFamily = FontFamily.Monospace),
              topLeft = Offset(p.x - 10f, h - 30f)
            )
          }
        }

        // Horizontal Lines (X grid - Radius & Diameter)
        for (d in 0..maxGridHeight step stepSizeMm) {
          val p = cncToCanvas(0.0, d.toDouble(), w, h)
          drawLine(
            color = Color(0xFF1E1E1E),
            start = Offset(0f, p.y),
            end = Offset(w, p.y),
            strokeWidth = 1f
          )
          // Labels along the right vertical axis
          if (p.y in 0f..h) {
            drawText(
              textMeasurer = textMeasurer,
              text = "Ø${d}",
              style = TextStyle(color = Color(0xFF555555), fontSize = 10.sp, fontFamily = FontFamily.Monospace),
              topLeft = Offset(w - 45f, p.y - 8f)
            )
          }
        }

        // 2. Centerline (Horizontal dashed line at bottom representing spindle axis X=0)
        val centerlinePStart = cncToCanvas(-maxGridLength.toDouble(), 0.0, w, h)
        val centerlinePEnd = cncToCanvas(20.0, 0.0, w, h)
        drawLine(
          color = AmberSecondary.copy(alpha = 0.5f),
          start = Offset(0f, centerlinePStart.y),
          end = Offset(w, centerlinePEnd.y),
          strokeWidth = 2f,
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(15f, 10f), 0f)
        )

        // Draw Spindle Z=0 Face Axis Line (vertical)
        val faceAxisPStart = cncToCanvas(0.0, 0.0, w, h)
        drawLine(
          color = Color(0xFF333333),
          start = Offset(faceAxisPStart.x, 0f),
          end = Offset(faceAxisPStart.x, h),
          strokeWidth = 1.5f,
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
        )

        // 3. Draw Finished Stock Shaded Volume (Metallic Gradient)
        if (profilePoints.size >= 2) {
          val upperProfilePath = Path()
          val sorted = profilePoints.sortedByDescending { it.z }
          
          val startP = cncToCanvas(sorted.first().z, sorted.first().diameter, w, h)
          upperProfilePath.moveTo(startP.x, startP.y)
          
          for (p in sorted) {
            val canvasP = cncToCanvas(p.z, p.diameter, w, h)
            upperProfilePath.lineTo(canvasP.x, canvasP.y)
          }
          
          // Connect to base centerline to close the polygon
          val lastP = cncToCanvas(sorted.last().z, sorted.last().diameter, w, h)
          val leftCenter = cncToCanvas(sorted.last().z, 0.0, w, h)
          val rightCenter = cncToCanvas(sorted.first().z, 0.0, w, h)
          
          upperProfilePath.lineTo(leftCenter.x, leftCenter.y)
          upperProfilePath.lineTo(rightCenter.x, rightCenter.y)
          upperProfilePath.close()

          // Draw filled turned model
          drawPath(
            path = upperProfilePath,
            brush = Brush.linearGradient(
              colors = listOf(Color(0xFF2C3E50), Color(0xFF7F8C8D)),
              start = Offset(0f, 0f),
              end = Offset(w, h)
            )
          )
        }

        // 4. Draw Raw Workpiece boundary cylinder (Teal Translucent overlay)
        val rawLeftBottom = cncToCanvas(-workpieceLength, 0.0, w, h)
        val rawRightTop = cncToCanvas(0.0, initialDia, w, h)
        val rawWidthPx = rawRightTop.x - rawLeftBottom.x
        val rawHeightPx = rawLeftBottom.y - rawRightTop.y

        if (rawWidthPx > 0 && rawHeightPx > 0) {
          drawRect(
            color = WorkpieceColor,
            topLeft = Offset(rawLeftBottom.x, rawRightTop.y),
            size = Size(rawWidthPx, rawHeightPx)
          )
          
          // Draw raw workpiece outline borders
          drawRect(
            color = Color(0xFF80CBC4).copy(alpha = 0.4f),
            topLeft = Offset(rawLeftBottom.x, rawRightTop.y),
            size = Size(rawWidthPx, rawHeightPx),
            style = Stroke(width = 1f)
          )
        }

        // 5. Draw Dotted Red Boundary line at the raw stock Radius height
        val boundaryStart = cncToCanvas(-workpieceLength - 20.0, initialDia, w, h)
        val boundaryEnd = cncToCanvas(15.0, initialDia, w, h)
        drawLine(
          color = WorkpieceBoundaryColor,
          start = Offset(boundaryStart.x, boundaryStart.y),
          end = Offset(boundaryEnd.x, boundaryEnd.y),
          strokeWidth = 2f,
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )

        // 6. Draw Full Planned G-Code Toolpath (highly translucent)
        gCodeMoves.zipWithNext().forEach { (m1, m2) ->
          val p1 = cncToCanvas(m1.z, m1.x, w, h)
          val p2 = cncToCanvas(m2.z, m2.x, w, h)
          val isFeed = m2.type == GCodeType.G01
          
          drawLine(
            color = if (isFeed) ToolPathFeed.copy(alpha = 0.25f) else ToolPathRapid.copy(alpha = 0.2f),
            start = p1,
            end = p2,
            strokeWidth = if (isFeed) 2f else 1f,
            pathEffect = if (isFeed) null else PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f)
          )
        }

        // 7. Draw Machined Toolpath up to the current simulation step (solid/flashing)
        if (currentAnimStep > 0 && currentAnimStep < gCodeMoves.size) {
          for (i in 0 until currentAnimStep) {
            val m1 = gCodeMoves[i]
            val m2 = gCodeMoves[i + 1]
            val p1 = cncToCanvas(m1.z, m1.x, w, h)
            val p2 = cncToCanvas(m2.z, m2.x, w, h)
            val isFeed = m2.type == GCodeType.G01

            drawLine(
              color = if (isFeed) ToolPathFeed else ToolPathRapid,
              start = p1,
              end = p2,
              strokeWidth = if (isFeed) 3f else 1.5f,
              pathEffect = if (isFeed) null else PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
            )
          }
        }

        // 8. Draw Target turning Profile line (thick solid amber)
        if (profilePoints.size >= 2) {
          val sorted = profilePoints.sortedByDescending { it.z }
          for (i in 0 until sorted.lastIndex) {
            val p1 = cncToCanvas(sorted[i].z, sorted[i].diameter, w, h)
            val p2 = cncToCanvas(sorted[i + 1].z, sorted[i + 1].diameter, w, h)
            
            // Outer outline (Main profile)
            drawLine(
              color = AmberPrimary,
              start = p1,
              end = p2,
              strokeWidth = 4f
            )

            // Mirrored reflection below centerline (faded)
            val m1 = cncToCanvas(sorted[i].z, -sorted[i].diameter, w, h)
            val m2 = cncToCanvas(sorted[i + 1].z, -sorted[i + 1].diameter, w, h)
            drawLine(
              color = AmberPrimary.copy(alpha = 0.25f),
              start = m1,
              end = m2,
              strokeWidth = 2.5f,
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
            )
          }
        }

        // 9. Draw interactive profile points (amber dots, only if not in segment mode)
        if (!useSegmentProfile) {
          profilePoints.forEach { p ->
            val pCanvas = cncToCanvas(p.z, p.diameter, w, h)
            val isActive = activePointId == p.id
            
            // Outer halo
            drawCircle(
              color = if (isActive) Color.White else AmberPrimary.copy(alpha = 0.3f),
              radius = if (isActive) 14f else 10f,
              center = pCanvas
            )
            // Solid dot
            drawCircle(
              color = if (isActive) AmberSecondary else AmberPrimary,
              radius = 6f,
              center = pCanvas
            )
          }
        }

        // 10. Draw Cutting Tool indexable insert (triangle)
        val currentMove = gCodeMoves.getOrNull(currentAnimStep)
        if (currentMove != null) {
          val toolPos = cncToCanvas(currentMove.z, currentMove.x, w, h)
          val tSize = 25f

          // Tool body shank
          val toolShankPath = Path().apply {
            moveTo(toolPos.x, toolPos.y)
            lineTo(toolPos.x + tSize, toolPos.y - tSize * 1.5f)
            lineTo(toolPos.x + tSize * 2.5f, toolPos.y - tSize * 1.2f)
            lineTo(toolPos.x + tSize * 2.0f, toolPos.y + tSize * 0.8f)
            close()
          }

          // Carbide indexable insert tip
          val insertPath = Path().apply {
            moveTo(toolPos.x, toolPos.y)
            lineTo(toolPos.x + tSize, toolPos.y - tSize * 0.8f)
            lineTo(toolPos.x + tSize * 0.4f, toolPos.y - tSize * 1.4f)
            close()
          }

          drawPath(path = toolShankPath, color = Color(0xFF424242))
          drawPath(path = insertPath, color = Color(0xFFFFB300)) // Golden carbide insert
          drawCircle(color = CuttingToolColor, radius = 5f, center = toolPos) // Cutting contact point
        }
      }

      // HUD overlay: Coordinate readouts (top left)
      Card(
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xCC000000)),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, AmberPrimary.copy(alpha = 0.3f))
      ) {
        Column(modifier = Modifier.padding(10.dp)) {
          val curMove = gCodeMoves.getOrNull(currentAnimStep)
          val zValue = curMove?.z ?: 0.0
          val xValue = curMove?.x ?: initialDia
          
          Text(
            text = "Z: ${String.format("%.3f", zValue)} mm",
            color = Color(0xFF00FF66),
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
          )
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = "X (Dia): ${String.format("%.3f", xValue)} mm",
            color = Color(0xFF00FF66),
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
          )
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = "Feed: $feedMmMin mm/min",
            color = TextLight,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp
          )
          Text(
            text = "Tool: $toolNumber",
            color = TextLight,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp
          )
        }
      }

      // Quick Help / Cursor position HUD (top right)
      Column(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(12.dp),
        horizontalAlignment = Alignment.End
      ) {
        Card(
          colors = CardDefaults.cardColors(containerColor = Color(0xCC000000)),
          shape = RoundedCornerShape(4.dp)
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            IconButton(
              onClick = { zoom = (zoom + 0.2f).coerceAtMost(3.0f) },
              modifier = Modifier.size(30.dp)
            ) {
              Icon(Icons.Default.Add, contentDescription = "Zoom In", tint = AmberPrimary, modifier = Modifier.size(16.dp))
            }
            IconButton(
              onClick = { zoom = (zoom - 0.2f).coerceAtLeast(0.5f) },
              modifier = Modifier.size(30.dp)
            ) {
              Icon(Icons.Default.Remove, contentDescription = "Zoom Out", tint = AmberPrimary, modifier = Modifier.size(16.dp))
            }
            IconButton(
              onClick = {
                zoom = 1.0f
                panZ = 0.0f
                panX = 0.0f
                hoverPosition = null
              },
              modifier = Modifier.size(30.dp)
            ) {
              Icon(Icons.Default.Refresh, contentDescription = "Reset View", tint = AmberPrimary, modifier = Modifier.size(16.dp))
            }
          }
        }

        Spacer(modifier = Modifier.height(4.dp))

        hoverPosition?.let { pos ->
          Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xDD212121)),
            shape = RoundedCornerShape(4.dp)
          ) {
            Text(
              text = "Cursor: Z${String.format("%.1f", pos.first)} Ø${String.format("%.1f", pos.second)}",
              color = AmberPrimary,
              fontSize = 10.sp,
              fontFamily = FontFamily.Monospace,
              modifier = Modifier.padding(6.dp)
            )
          }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Drawing system "+" floating button
        FloatingActionButton(
          onClick = { showToolPicker = true },
          containerColor = AmberPrimary,
          contentColor = OnAmber,
          modifier = Modifier
            .size(44.dp)
            .testTag("add_segment_fab"),
          shape = RoundedCornerShape(8.dp)
        ) {
          Icon(
            imageVector = Icons.Default.Add,
            contentDescription = "Add Custom Segment",
            modifier = Modifier.size(22.dp)
          )
        }
      }

      // Touch gesture guides bottom overlay
      Text(
        text = "Drag grid to pan • Double-tap grid to add points • Drag dots to reshape",
        color = Color(0xFF666666),
        fontSize = 9.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(8.dp)
      )
    }

    // C. SIMULATION CONTROLS BAR (ALWAYS VISIBLE MID-BAR)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(Color(0xFF1E1E1E))
        .padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = {
            if (gCodeMoves.isNotEmpty()) {
              if (currentAnimStep >= gCodeMoves.lastIndex) {
                currentAnimStep = 0
              }
              isSimulating = !isSimulating
            }
          },
          modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (isSimulating) Color(0x33FF5252) else Color(0x3300E676))
            .size(40.dp)
        ) {
          Icon(
            imageVector = if (isSimulating) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isSimulating) "Pause" else "Play",
            tint = if (isSimulating) Color(0xFFFF5252) else Color(0xFF00E676)
          )
        }

        Spacer(modifier = Modifier.width(8.dp))

        IconButton(
          onClick = {
            isSimulating = false
            currentAnimStep = 0
          },
          modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF2D2D2D))
            .size(40.dp)
        ) {
          Icon(
            imageVector = Icons.Default.Replay,
            contentDescription = "Reset Simulation",
            tint = TextLight
          )
        }
      }

      // Speed Multiplier Sliders
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f).padding(start = 16.dp)
      ) {
        Text(
          text = "Speed:",
          color = TextDim,
          fontSize = 11.sp,
          fontFamily = FontFamily.Monospace
        )
        Slider(
          value = simSpeed,
          onValueChange = { simSpeed = it },
          valueRange = 0.5f..5.0f,
          steps = 8,
          colors = SliderDefaults.colors(
            thumbColor = AmberPrimary,
            activeTrackColor = AmberPrimary,
            inactiveTrackColor = Color(0xFF333333)
          ),
          modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
        )
        Text(
          text = "${String.format("%.1f", simSpeed)}x",
          color = AmberPrimary,
          fontSize = 11.sp,
          fontFamily = FontFamily.Monospace,
          modifier = Modifier.width(32.dp)
        )
      }
    }

    // D. TAB ROW (BOTTOM 45%)
    TabRow(
      selectedTabIndex = selectedTab,
      containerColor = Color(0xFF151515),
      contentColor = AmberPrimary,
      indicator = { tabPositions ->
        TabRowDefaults.SecondaryIndicator(
          modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
          color = AmberPrimary
        )
      }
    ) {
      Tab(
        selected = selectedTab == 0,
        onClick = { selectedTab = 0 },
        text = { Text("Parameters", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
      )
      Tab(
        selected = selectedTab == 1,
        onClick = { selectedTab = 1 },
        text = { Text("Profile Editor", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
      )
      Tab(
        selected = selectedTab == 2,
        onClick = { selectedTab = 2 },
        text = { Text("G-Code (${gCodeMoves.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
      )
    }

    // E. BOTTOM PANEL BODY (SCROLLABLE TAB CONTENT)
    Box(
      modifier = Modifier
        .weight(0.45f)
        .fillMaxWidth()
        .background(Color(0xFF121212))
    ) {
      when (selectedTab) {
        0 -> ParametersTab(
          rpmStr = rpmStr,
          cuttingSpeedStr = cuttingSpeedStr,
          depthOfCutStr = depthOfCutStr,
          feedRateStr = feedRateStr,
          feedMmMin = feedMmMin,
          initialDiaStr = initialDiaStr,
          workpieceLengthStr = workpieceLengthStr,
          finishingAllowanceStr = finishingAllowanceStr,
          toolNumber = toolNumber,
          coolant = coolant,
          totalDepthToRemove = totalDepthToRemove,
          totalPassesCount = totalPassesCount,
          onRpmChanged = { onRpmChanged(it) },
          onCuttingSpeedChanged = { onCuttingSpeedChanged(it) },
          onDepthOfCutChanged = { depthOfCutStr = it },
          onFeedRateChanged = { feedRateStr = it },
          onInitialDiaChanged = { initialDiaStr = it },
          onWorkpieceLengthChanged = { workpieceLengthStr = it },
          onFinishingAllowanceChanged = { finishingAllowanceStr = it },
          onToolNumberChanged = { toolNumber = it },
          onCoolantChanged = { coolant = it },
          focusManager = focusManager,
          keyboardController = keyboardController
        )

        1 -> ProfileEditorTab(
          profilePoints = profilePoints,
          initialDia = initialDia,
          workpieceLength = workpieceLength,
          onPointsChanged = { presetProfilePoints = it },
          onLoadPreset = { presetName ->
            CncCamEngine.presets[presetName]?.let {
              presetProfilePoints = it
              useSegmentProfile = false
              currentAnimStep = 0
              isSimulating = false
              Toast.makeText(context, "Preset '$presetName' Loaded", Toast.LENGTH_SHORT).show()
            }
          },
          useSegmentProfile = useSegmentProfile,
          onUseSegmentProfileChanged = { useSegmentProfile = it },
          segments = segments,
          onSegmentsChanged = { segments = it }
        )

        2 -> GCodeTab(
          gCodeMoves = gCodeMoves,
          currentStep = currentAnimStep,
          onStepSelect = { currentAnimStep = it },
          context = context,
          initialDia = initialDia,
          minProfileDia = minProfileDia,
          totalDepthToRemove = totalDepthToRemove,
          depthOfCut = depthOfCut,
          totalPassesCount = totalPassesCount
        )
      }
    }
  }

  if (showToolPicker) {
    SegmentAddDialog(
      onDismiss = { showToolPicker = false },
      onAddSegment = { segment ->
        segments = segments + segment
        useSegmentProfile = true
        showToolPicker = false
        currentAnimStep = 0
        isSimulating = false
        Toast.makeText(context, "Segment added. G-Code updated.", Toast.LENGTH_SHORT).show()
      }
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParametersTab(
  rpmStr: String,
  cuttingSpeedStr: String,
  depthOfCutStr: String,
  feedRateStr: String,
  feedMmMin: Int,
  initialDiaStr: String,
  workpieceLengthStr: String,
  finishingAllowanceStr: String,
  toolNumber: String,
  coolant: Boolean,
  totalDepthToRemove: Double,
  totalPassesCount: Int,
  onRpmChanged: (String) -> Unit,
  onCuttingSpeedChanged: (String) -> Unit,
  onDepthOfCutChanged: (String) -> Unit,
  onFeedRateChanged: (String) -> Unit,
  onInitialDiaChanged: (String) -> Unit,
  onWorkpieceLengthChanged: (String) -> Unit,
  onFinishingAllowanceChanged: (String) -> Unit,
  onToolNumberChanged: (String) -> Unit,
  onCoolantChanged: (Boolean) -> Unit,
  focusManager: androidx.compose.ui.focus.FocusManager,
  keyboardController: androidx.compose.ui.platform.SoftwareKeyboardController?
) {
  val scrollState = rememberScrollState()

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(scrollState)
      .padding(16.dp)
  ) {
    // Group 1: Speed & Feed Card
    ParameterCard(title = "Spindle & Feeds (Linked Math)") {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Box(modifier = Modifier.weight(1f).minimumInteractiveComponentSize()) {
          CncTextField(
            value = rpmStr,
            onValueChange = onRpmChanged,
            label = "RPM",
            suffix = "rev/min",
            keyboardType = KeyboardType.Number,
            focusManager = focusManager,
            keyboardController = keyboardController
          )
        }
        Box(modifier = Modifier.weight(1f).minimumInteractiveComponentSize()) {
          CncTextField(
            value = cuttingSpeedStr,
            onValueChange = onCuttingSpeedChanged,
            label = "Cutting Speed",
            suffix = "m/min",
            keyboardType = KeyboardType.Decimal,
            focusManager = focusManager,
            keyboardController = keyboardController
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Box(modifier = Modifier.weight(1f).minimumInteractiveComponentSize()) {
          CncTextField(
            value = feedRateStr,
            onValueChange = onFeedRateChanged,
            label = "Feed Rate",
            suffix = "mm/rev",
            keyboardType = KeyboardType.Decimal,
            focusManager = focusManager,
            keyboardController = keyboardController
          )
        }
        // Auto-calculated Feed readout
        Card(
          modifier = Modifier
            .weight(1f)
            .height(56.dp)
            .border(1.dp, Color(0xFF333333), RoundedCornerShape(4.dp)),
          colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E))
        ) {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.Center
          ) {
            Text("Feed (Auto-calculated)", color = TextDim, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            Text("$feedMmMin mm/min", color = AmberPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Group 2: Workpiece Dimensions Card
    ParameterCard(title = "Workpiece & Stock") {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Box(modifier = Modifier.weight(1f).minimumInteractiveComponentSize()) {
          CncTextField(
            value = initialDiaStr,
            onValueChange = onInitialDiaChanged,
            label = "Initial Diameter",
            suffix = "mm",
            keyboardType = KeyboardType.Decimal,
            focusManager = focusManager,
            keyboardController = keyboardController
          )
        }
        Box(modifier = Modifier.weight(1f).minimumInteractiveComponentSize()) {
          CncTextField(
            value = workpieceLengthStr,
            onValueChange = onWorkpieceLengthChanged,
            label = "Stock Length",
            suffix = "mm",
            keyboardType = KeyboardType.Decimal,
            focusManager = focusManager,
            keyboardController = keyboardController
          )
        }
      }
      
      Spacer(modifier = Modifier.height(10.dp))

      Box(modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()) {
        CncTextField(
          value = finishingAllowanceStr,
          onValueChange = onFinishingAllowanceChanged,
          label = "Finishing Allowance",
          suffix = "mm",
          keyboardType = KeyboardType.Decimal,
          focusManager = focusManager,
          keyboardController = keyboardController
        )
      }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Group 3: Process Settings Card
    ParameterCard(title = "Tooling & Coolant") {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.Center
      ) {
        Box(modifier = Modifier.weight(1.2f).minimumInteractiveComponentSize()) {
          CncTextField(
            value = depthOfCutStr,
            onValueChange = onDepthOfCutChanged,
            label = "Depth of Cut (ap)",
            suffix = "mm/pass",
            keyboardType = KeyboardType.Decimal,
            focusManager = focusManager,
            keyboardController = keyboardController
          )
        }

        // Tool Dropdown Box
        var expandedToolMenu by remember { mutableStateOf(false) }
        Box(
          modifier = Modifier
            .weight(0.8f)
            .height(56.dp)
            .border(1.dp, Color(0xFF333333), RoundedCornerShape(4.dp))
            .clickable { expandedToolMenu = true }
            .padding(horizontal = 12.dp),
          contentAlignment = Alignment.CenterStart
        ) {
          Column {
            Text("Tool No.", color = TextDim, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(toolNumber, color = TextLight, fontSize = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
              Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Tool", tint = AmberPrimary, modifier = Modifier.size(18.dp))
            }
          }

          DropdownMenu(
            expanded = expandedToolMenu,
            onDismissRequest = { expandedToolMenu = false },
            modifier = Modifier.background(Color(0xFF222222))
          ) {
            listOf("T01", "T02", "T03", "T04").forEach { t ->
              DropdownMenuItem(
                text = { Text(t, color = TextLight, fontFamily = FontFamily.Monospace) },
                onClick = {
                  onToolNumberChanged(t)
                  expandedToolMenu = false
                }
              )
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      // Coolant toggle row
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { onCoolantChanged(!coolant) }
          .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Column {
          Text("Enable Flood Coolant", color = TextLight, fontSize = 14.sp, fontWeight = FontWeight.Medium)
          Text("Appends M08 (ON) and M09 (OFF) commands", color = TextDim, fontSize = 11.sp)
        }
        Switch(
          checked = coolant,
          onCheckedChange = onCoolantChanged,
          colors = SwitchDefaults.colors(
            checkedThumbColor = AmberPrimary,
            checkedTrackColor = AmberSecondary.copy(alpha = 0.5f),
            uncheckedThumbColor = Color.Gray,
            uncheckedTrackColor = Color(0xFF222222)
          )
        )
      }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Group 4: Pass Calculations Card
    ParameterCard(title = "Pass Calculations") {
      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Max Depth to Remove (Radial):", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
          Text("${String.format("%.1f", totalDepthToRemove)} mm", color = TextLight, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Roughing Passes Required:", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
          Text("$totalPassesCount passes", color = AmberPrimary, fontSize = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = Color(0xFF2A2A2A), thickness = 0.5.dp)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = "Formula: Ceil(Total Depth / Depth of Cut)\n• Total Depth = (Initial Ø - Min Profile Ø) / 2\n• Min Profile Ø = calculated from profile",
          color = TextDim,
          fontSize = 9.sp,
          fontFamily = FontFamily.Monospace,
          style = TextStyle(lineHeight = 13.sp)
        )
      }
    }
  }
}

@Composable
fun ProfileEditorTab(
  profilePoints: List<ProfilePoint>,
  initialDia: Double,
  workpieceLength: Double,
  onPointsChanged: (List<ProfilePoint>) -> Unit,
  onLoadPreset: (String) -> Unit,
  useSegmentProfile: Boolean,
  onUseSegmentProfileChanged: (Boolean) -> Unit,
  segments: List<ProfileSegment>,
  onSegmentsChanged: (List<ProfileSegment>) -> Unit
) {
  val scrollState = rememberScrollState()

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(12.dp)
  ) {
    // Top Selector: Segments Mode vs Presets/Points Mode
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 12.dp)
        .background(Color(0xFF1B1B1B), RoundedCornerShape(4.dp))
        .border(1.dp, Color(0xFF2C2C2C), RoundedCornerShape(4.dp))
        .padding(4.dp)
    ) {
      Box(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(4.dp))
          .background(if (useSegmentProfile) AmberPrimary else Color.Transparent)
          .clickable { onUseSegmentProfileChanged(true) }
          .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Default.Gesture,
            contentDescription = "Draw Custom Segments",
            tint = if (useSegmentProfile) OnAmber else TextLight,
            modifier = Modifier.size(16.dp)
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            "Draw Segments",
            color = if (useSegmentProfile) OnAmber else TextLight,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
          )
        }
      }

      Box(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(4.dp))
          .background(if (!useSegmentProfile) AmberPrimary else Color.Transparent)
          .clickable { onUseSegmentProfileChanged(false) }
          .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = "Presets & Free Points",
            tint = if (!useSegmentProfile) OnAmber else TextLight,
            modifier = Modifier.size(16.dp)
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            "Presets / Points",
            color = if (!useSegmentProfile) OnAmber else TextLight,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
          )
        }
      }
    }

    if (useSegmentProfile) {
      // MODE A: Interactive Drawing Segment List
      SegmentEditorSection(
        segments = segments,
        onSegmentsChanged = onSegmentsChanged,
        initialDia = initialDia,
        workpieceLength = workpieceLength
      )
    } else {
      // MODE B: Classical Preset Loaders & Manual Point List
      Text("Load Sample Profiles", color = AmberPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
      Spacer(modifier = Modifier.height(6.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        CncCamEngine.presets.keys.forEach { presetName ->
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(4.dp))
              .background(Color(0xFF1E1E1E))
              .border(1.dp, Color(0xFF333333), RoundedCornerShape(4.dp))
              .clickable { onLoadPreset(presetName) }
              .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
          ) {
            Text(
              text = presetName.replace(" Shaft", ""),
              color = TextLight,
              fontSize = 10.sp,
              fontWeight = FontWeight.Bold,
              fontFamily = FontFamily.Monospace
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Profile Points List (${profilePoints.size})",
          color = AmberPrimary,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          fontFamily = FontFamily.Monospace
        )
        
        Button(
          onClick = {
            val newId = System.currentTimeMillis().toString()
            val lastPoint = profilePoints.lastOrNull()
            val nextZ = ((lastPoint?.z ?: 0.0) - 10.0).coerceAtLeast(-workpieceLength)
            val nextD = (lastPoint?.diameter ?: 20.0).coerceIn(0.0, initialDia)
            val newPoint = ProfilePoint(newId, nextZ, nextD)
            onPointsChanged((profilePoints + newPoint).sortedByDescending { it.z })
          },
          colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF222222)),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
          shape = RoundedCornerShape(4.dp),
          modifier = Modifier.height(28.dp)
        ) {
          Icon(Icons.Default.Add, contentDescription = "Add Point", tint = AmberPrimary, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(2.dp))
          Text("Add Pt", color = AmberPrimary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .border(1.dp, Color(0xFF222222), RoundedCornerShape(4.dp))
          .background(Color(0xFF151515))
      ) {
        if (profilePoints.isEmpty()) {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No profile points. Double-tap on canvas to add.", color = TextDim, fontSize = 12.sp)
          }
        } else {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .verticalScroll(scrollState)
              .padding(4.dp)
          ) {
            profilePoints.forEachIndexed { idx, point ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 4.dp, horizontal = 4.dp)
                  .background(Color(0xFF1E1E1E), RoundedCornerShape(4.dp))
                  .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(4.dp))
                  .padding(vertical = 4.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(
                  text = "P${idx + 1}",
                  color = AmberPrimary,
                  fontSize = 12.sp,
                  fontFamily = FontFamily.Monospace,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier.width(28.dp)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text("Z:", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                  Spacer(modifier = Modifier.width(4.dp))
                  CoordinateInputBox(
                    value = point.z.toString(),
                    onValueChange = { input ->
                      val newVal = input.toDoubleOrNull()
                      if (newVal != null) {
                        val constrainedZ = newVal.coerceIn(-workpieceLength, 0.0)
                        onPointsChanged(
                          profilePoints.map { p ->
                            if (p.id == point.id) p.copy(z = constrainedZ) else p
                          }.sortedByDescending { it.z }
                        )
                      }
                    }
                  )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text("Ø:", color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                  Spacer(modifier = Modifier.width(4.dp))
                  CoordinateInputBox(
                    value = point.diameter.toString(),
                    onValueChange = { input ->
                      val newVal = input.toDoubleOrNull()
                      if (newVal != null) {
                        val constrainedD = newVal.coerceIn(0.0, initialDia)
                        onPointsChanged(
                          profilePoints.map { p ->
                            if (p.id == point.id) p.copy(diameter = constrainedD) else p
                          }
                        )
                      }
                    }
                  )
                }

                IconButton(
                  onClick = {
                    onPointsChanged(profilePoints.filter { it.id != point.id })
                  },
                  modifier = Modifier.size(32.dp)
                ) {
                  Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete point",
                    tint = Color(0xFFFF5252),
                    modifier = Modifier.size(16.dp)
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun SegmentEditorSection(
  segments: List<ProfileSegment>,
  onSegmentsChanged: (List<ProfileSegment>) -> Unit,
  initialDia: Double,
  workpieceLength: Double
) {
  val scrollState = rememberScrollState()

  Column(
    modifier = Modifier.fillMaxSize()
  ) {
    // Start Base Diameter Segment Editor
    val startSegment = segments.firstOrNull { it is ProfileSegment.Start } as? ProfileSegment.Start
    if (startSegment != null) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(vertical = 4.dp)
          .background(Color(0xFF1E1E1E), RoundedCornerShape(4.dp))
          .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(4.dp))
          .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.PlayArrow, contentDescription = "Start Profile", tint = AmberPrimary, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Start Diameter (Ø):", color = TextLight, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        }
        
        Row(verticalAlignment = Alignment.CenterVertically) {
          CoordinateInputBox(
            value = startSegment.diameter.toString(),
            onValueChange = { newValStr ->
              val newVal = newValStr.toDoubleOrNull()
              if (newVal != null) {
                val clampedVal = newVal.coerceIn(0.0, initialDia)
                onSegmentsChanged(
                  segments.map { s ->
                    if (s.id == startSegment.id) ProfileSegment.Start(s.id, clampedVal) else s
                  }
                )
              }
            }
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text("mm", color = TextDim, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
      }
    }

    Spacer(modifier = Modifier.height(4.dp))

    // List of added drawing segments
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .border(1.dp, Color(0xFF222222), RoundedCornerShape(4.dp))
        .background(Color(0xFF151515))
    ) {
      val nonStartSegments = segments.filter { it !is ProfileSegment.Start }
      if (nonStartSegments.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            text = "No segments. Click the '+' button at the top-right of the canvas to start drawing your profile!",
            color = TextDim,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(16.dp),
            style = TextStyle(lineHeight = 16.sp)
          )
        }
      } else {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(4.dp)
        ) {
          nonStartSegments.forEachIndexed { idx, segment ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp, horizontal = 4.dp)
                .background(Color(0xFF1E1E1E), RoundedCornerShape(4.dp))
                .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
              ) {
                Box(
                  modifier = Modifier
                    .size(20.dp)
                    .background(AmberSecondary.copy(alpha = 0.2f), RoundedCornerShape(10.dp)),
                  contentAlignment = Alignment.Center
                ) {
                  Text(
                    "${idx + 1}",
                    color = AmberPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                  )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                  Text(
                    segment.label,
                    color = TextLight,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                  )
                  Text(
                    "Profile Segment ${idx + 1}",
                    color = TextDim,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                  )
                }
              }

              // Segment delete button
              IconButton(
                onClick = {
                  onSegmentsChanged(segments.filter { it.id != segment.id })
                },
                modifier = Modifier.size(32.dp)
              ) {
                Icon(
                  imageVector = Icons.Default.Delete,
                  contentDescription = "Delete Segment",
                  tint = Color(0xFFFF5252),
                  modifier = Modifier.size(16.dp)
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun SegmentAddDialog(
  onDismiss: () -> Unit,
  onAddSegment: (ProfileSegment) -> Unit
) {
  var selectedType by remember { mutableStateOf(0) } // 0: Horizontal, 1: Vertical, 2: Inclined, 3: Arc

  // Inputs
  var lengthStr by remember { mutableStateOf("15.0") }
  var depthStr by remember { mutableStateOf("10.0") }
  var angleStr by remember { mutableStateOf("30.0") }
  var radiusStr by remember { mutableStateOf("10.0") }
  var sweepAngleStr by remember { mutableStateOf("90.0") }
  var isOutward by remember { mutableStateOf(true) }
  var isConvex by remember { mutableStateOf(true) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        "Draw Profile Segment",
        color = AmberPrimary,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace
      )
    },
    containerColor = Color(0xFF1A1A1A),
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
      ) {
        // Tab row styled selector for safety and visual elegance
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF222222), RoundedCornerShape(4.dp))
            .padding(2.dp)
        ) {
          listOf("Horiz", "Vert", "Incline", "Arc").forEachIndexed { index, name ->
            val isSel = selectedType == index
            Box(
              modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(4.dp))
                .background(if (isSel) AmberPrimary else Color.Transparent)
                .clickable { selectedType = index }
                .padding(vertical = 6.dp),
              contentAlignment = Alignment.Center
            ) {
              Text(
                name,
                color = if (isSel) OnAmber else TextLight,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        when (selectedType) {
          0 -> { // Horizontal
            OutlinedTextField(
              value = lengthStr,
              onValueChange = { lengthStr = it },
              label = { Text("Z-Length (Z move)", color = TextDim) },
              suffix = { Text("mm", color = TextDim) },
              textStyle = TextStyle(color = TextLight, fontFamily = FontFamily.Monospace),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberPrimary,
                unfocusedBorderColor = Color(0xFF444444),
                focusedContainerColor = Color(0xFF111111),
                unfocusedContainerColor = Color(0xFF111111)
              ),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text("Tool feeds leftward along spindle centerline.", color = TextDim, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
          }
          1 -> { // Vertical
            OutlinedTextField(
              value = depthStr,
              onValueChange = { depthStr = it },
              label = { Text("Radial Depth (X move)", color = TextDim) },
              suffix = { Text("mm", color = TextDim) },
              textStyle = TextStyle(color = TextLight, fontFamily = FontFamily.Monospace),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberPrimary,
                unfocusedBorderColor = Color(0xFF444444),
                focusedContainerColor = Color(0xFF111111),
                unfocusedContainerColor = Color(0xFF111111)
              ),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text("Direction:", color = TextLight, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(true to "Outward Ø+", false to "Inward Ø-").forEach { (out, lbl) ->
                  val isSel = isOutward == out
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(4.dp))
                      .background(if (isSel) AmberPrimary else Color(0xFF2A2A2A))
                      .clickable { isOutward = out }
                      .padding(horizontal = 8.dp, vertical = 6.dp)
                  ) {
                    Text(lbl, color = if (isSel) OnAmber else TextLight, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                  }
                }
              }
            }
          }
          2 -> { // Inclined
            OutlinedTextField(
              value = lengthStr,
              onValueChange = { lengthStr = it },
              label = { Text("Taper Length", color = TextDim) },
              suffix = { Text("mm", color = TextDim) },
              textStyle = TextStyle(color = TextLight, fontFamily = FontFamily.Monospace),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberPrimary,
                unfocusedBorderColor = Color(0xFF444444),
                focusedContainerColor = Color(0xFF111111),
                unfocusedContainerColor = Color(0xFF111111)
              ),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
              value = angleStr,
              onValueChange = { angleStr = it },
              label = { Text("Taper Angle", color = TextDim) },
              suffix = { Text("deg", color = TextDim) },
              textStyle = TextStyle(color = TextLight, fontFamily = FontFamily.Monospace),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberPrimary,
                unfocusedBorderColor = Color(0xFF444444),
                focusedContainerColor = Color(0xFF111111),
                unfocusedContainerColor = Color(0xFF111111)
              ),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text("Slope Direction:", color = TextLight, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(true to "Outward Ø+", false to "Inward Ø-").forEach { (out, lbl) ->
                  val isSel = isOutward == out
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(4.dp))
                      .background(if (isSel) AmberPrimary else Color(0xFF2A2A2A))
                      .clickable { isOutward = out }
                      .padding(horizontal = 8.dp, vertical = 6.dp)
                  ) {
                    Text(lbl, color = if (isSel) OnAmber else TextLight, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                  }
                }
              }
            }
          }
          3 -> { // Arc
            OutlinedTextField(
              value = radiusStr,
              onValueChange = { radiusStr = it },
              label = { Text("Arc Radius", color = TextDim) },
              suffix = { Text("mm", color = TextDim) },
              textStyle = TextStyle(color = TextLight, fontFamily = FontFamily.Monospace),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberPrimary,
                unfocusedBorderColor = Color(0xFF444444),
                focusedContainerColor = Color(0xFF111111),
                unfocusedContainerColor = Color(0xFF111111)
              ),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
              value = sweepAngleStr,
              onValueChange = { sweepAngleStr = it },
              label = { Text("Sweep Angle (e.g. 90, 180)", color = TextDim) },
              suffix = { Text("deg", color = TextDim) },
              textStyle = TextStyle(color = TextLight, fontFamily = FontFamily.Monospace),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberPrimary,
                unfocusedBorderColor = Color(0xFF444444),
                focusedContainerColor = Color(0xFF111111),
                unfocusedContainerColor = Color(0xFF111111)
              ),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text("Sweep Direction:", color = TextLight, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(true to "Outward Ø+", false to "Inward Ø-").forEach { (out, lbl) ->
                  val isSel = isOutward == out
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(4.dp))
                      .background(if (isSel) AmberPrimary else Color(0xFF2A2A2A))
                      .clickable { isOutward = out }
                      .padding(horizontal = 8.dp, vertical = 6.dp)
                  ) {
                    Text(lbl, color = if (isSel) OnAmber else TextLight, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                  }
                }
              }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text("Curvature Type:", color = TextLight, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(true to "Convex", false to "Concave").forEach { (conv, lbl) ->
                  val isSel = isConvex == conv
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(4.dp))
                      .background(if (isSel) AmberPrimary else Color(0xFF2A2A2A))
                      .clickable { isConvex = conv }
                      .padding(horizontal = 8.dp, vertical = 6.dp)
                  ) {
                    Text(lbl, color = if (isSel) OnAmber else TextLight, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val id = System.currentTimeMillis().toString()
          val segment = when (selectedType) {
            0 -> {
              val len = lengthStr.toDoubleOrNull() ?: 15.0
              ProfileSegment.Horizontal(id, len)
            }
            1 -> {
              val dep = depthStr.toDoubleOrNull() ?: 10.0
              ProfileSegment.Vertical(id, dep, isOutward)
            }
            2 -> {
              val len = lengthStr.toDoubleOrNull() ?: 15.0
              val ang = angleStr.toDoubleOrNull() ?: 30.0
              ProfileSegment.Inclined(id, len, ang, isOutward)
            }
            3 -> {
              val rad = radiusStr.toDoubleOrNull() ?: 10.0
              val sweep = sweepAngleStr.toDoubleOrNull() ?: 90.0
              ProfileSegment.Arc(id, rad, sweep, isOutward, isConvex)
            }
            else -> ProfileSegment.Horizontal(id, 15.0)
          }
          onAddSegment(segment)
        },
        colors = ButtonDefaults.buttonColors(containerColor = AmberPrimary)
      ) {
        Text("Draw Segment", color = OnAmber, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel", color = TextDim, fontFamily = FontFamily.Monospace)
      }
    }
  )
}

@Composable
fun CoordinateInputBox(value: String, onValueChange: (String) -> Unit) {
  var textState by remember(value) { mutableStateOf(value) }

  Box(
    modifier = Modifier
      .width(55.dp)
      .height(30.dp)
      .background(Color(0xFF101010), RoundedCornerShape(2.dp))
      .border(0.5.dp, Color(0xFF444444), RoundedCornerShape(2.dp))
      .padding(horizontal = 4.dp),
    contentAlignment = Alignment.Center
  ) {
    androidx.compose.foundation.text.BasicTextField(
      value = textState,
      onValueChange = {
        textState = it
        onValueChange(it)
      },
      textStyle = TextStyle(
        color = TextLight,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold
      ),
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done
      ),
      singleLine = true
    )
  }
}

@Composable
fun GCodeTab(
  gCodeMoves: List<GCodeMove>,
  currentStep: Int,
  onStepSelect: (Int) -> Unit,
  context: Context,
  initialDia: Double,
  minProfileDia: Double,
  totalDepthToRemove: Double,
  depthOfCut: Double,
  totalPassesCount: Int
) {
  var isGenerated by remember(gCodeMoves) { mutableStateOf(false) }

  // Full raw G-code program text
  val gCodeText = remember(gCodeMoves) {
    gCodeMoves.joinToString("\n") { it.gcode }
  }

  // Activity Result Launcher for downloading/saving file
  val saveLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("text/plain")
  ) { uri ->
    if (uri != null) {
      try {
        context.contentResolver.openOutputStream(uri)?.use { outputStream ->
          outputStream.write(gCodeText.toByteArray())
        }
        Toast.makeText(context, "File downloaded/saved successfully!", Toast.LENGTH_SHORT).show()
      } catch (e: Exception) {
        Toast.makeText(context, "Error saving file: ${e.message}", Toast.LENGTH_SHORT).show()
      }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(14.dp)
  ) {
    if (!isGenerated) {
      // PRE-GENERATION CALCULATIONS & COMPILER PANEL
      Card(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF161616)),
        border = BorderStroke(1.dp, Color(0xFF2C2C2C))
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
          verticalArrangement = Arrangement.SpaceBetween
        ) {
          Column {
            Text(
              text = "FANUC G-CODE COMPILER",
              color = AmberPrimary,
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold,
              fontFamily = FontFamily.Monospace,
              letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(14.dp))

            Text(
              text = "Verify lathe machining parameters before generating absolute numerical control blocks:",
              color = TextLight,
              fontSize = 12.sp,
              style = TextStyle(lineHeight = 17.sp)
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Parameter Rows
            listOf(
              "Initial Workpiece Dia (Ø)" to "${String.format("%.1f", initialDia)} mm",
              "Minimum Profile Dia (Ø)" to "${String.format("%.1f", minProfileDia)} mm",
              "Total Metal depth to remove" to "${String.format("%.2f", totalDepthToRemove)} mm (radial)",
              "Depth of Cut per pass (ap)" to "${String.format("%.2f", depthOfCut)} mm",
            ).forEach { (lbl, valStr) ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(lbl, color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text(valStr, color = TextLight, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
              }
              HorizontalDivider(color = Color(0xFF222222), thickness = 0.5.dp)
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Highlighted Total Passes Readout
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF221A0A), RoundedCornerShape(4.dp))
                .border(1.dp, AmberSecondary.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                .padding(12.dp)
            ) {
              Column {
                Text(
                  "CALCULATED PASSES COUNT",
                  color = AmberPrimary,
                  fontSize = 10.sp,
                  fontWeight = FontWeight.Bold,
                  fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.Bottom
                ) {
                  Text(
                    text = "$totalPassesCount passes",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                  )
                  Text(
                    text = "Formula: Ceil(depth / ap)",
                    color = TextDim,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                  )
                }
              }
            }
          }

          Button(
            onClick = {
              isGenerated = true
              Toast.makeText(context, "FANUC Lathe G-Code Generated!", Toast.LENGTH_SHORT).show()
            },
            colors = ButtonDefaults.buttonColors(containerColor = AmberPrimary),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp)
              .testTag("generate_gcode_button")
          ) {
            Icon(Icons.Default.Build, contentDescription = "Generate G-Code", tint = OnAmber)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              "GENERATE G-CODE",
              color = OnAmber,
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold,
              fontFamily = FontFamily.Monospace
            )
          }
        }
      }
    } else {
      // POST-GENERATION DISPLAY: SCROLLABLE DARK TEXTAREA & CONTROLS
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text(
            text = "O0001.NC - FANUC COMPATIBLE",
            color = AmberPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
          )
          Text(
            text = "Total Passes: $totalPassesCount  |  Size: ${gCodeMoves.size} blocks",
            color = TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
          )
        }

        IconButton(
          onClick = { isGenerated = false },
          modifier = Modifier.size(32.dp)
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Show compiler summary",
            tint = TextDim
          )
        }
      }

      // Scrollable Dark Monospaced Textarea representing CNC Terminal
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .border(1.dp, Color(0xFF333333), RoundedCornerShape(4.dp))
          .background(Color(0xFF070707))
          .padding(10.dp)
      ) {
        val textareaScrollState = rememberScrollState()
        androidx.compose.foundation.text.BasicTextField(
          value = gCodeText,
          onValueChange = {},
          readOnly = true,
          textStyle = TextStyle(
            color = Color(0xFF00FF66), // Retro Matrix Green for readability and industrial theme
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 16.sp
          ),
          modifier = Modifier
            .fillMaxSize()
            .verticalScroll(textareaScrollState)
            .testTag("gcode_dark_textarea")
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      // Clipboard Copy and .nc download buttons
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Button(
          onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("CNC Lathe G-Code", gCodeText)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(context, "G-Code copied to clipboard!", Toast.LENGTH_SHORT).show()
          },
          colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF222222)),
          shape = RoundedCornerShape(4.dp),
          border = BorderStroke(1.dp, Color(0xFF444444)),
          modifier = Modifier
            .weight(1f)
            .height(40.dp)
            .testTag("copy_to_clipboard_button")
        ) {
          Icon(Icons.Default.ContentCopy, contentDescription = "Copy G-Code", tint = AmberPrimary, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Copy", color = AmberPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }

        Button(
          onClick = {
            try {
              saveLauncher.launch("O0001.nc")
            } catch (e: Exception) {
              Toast.makeText(context, "Save picker failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = AmberPrimary),
          shape = RoundedCornerShape(4.dp),
          modifier = Modifier
            .weight(1f)
            .height(40.dp)
            .testTag("download_nc_button")
        ) {
          Icon(Icons.Default.Download, contentDescription = "Download as .nc file", tint = OnAmber, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Download .nc", color = OnAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
      }
    }
  }
}

@Composable
fun ParameterCard(
  title: String,
  content: @Composable ColumnScope.() -> Unit
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(6.dp),
    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
    border = BorderStroke(1.dp, Color(0xFF2A2A2A))
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Text(
        text = title.uppercase(),
        color = AmberPrimary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 0.5.sp
      )
      Spacer(modifier = Modifier.height(10.dp))
      content()
    }
  }
}

@Composable
fun CncTextField(
  value: String,
  onValueChange: (String) -> Unit,
  label: String,
  suffix: String,
  keyboardType: KeyboardType,
  focusManager: androidx.compose.ui.focus.FocusManager,
  keyboardController: androidx.compose.ui.platform.SoftwareKeyboardController?
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
    suffix = { Text(suffix, fontSize = 11.sp, color = TextDim, fontFamily = FontFamily.Monospace) },
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = AmberPrimary,
      unfocusedBorderColor = Color(0xFF333333),
      focusedLabelColor = AmberPrimary,
      unfocusedLabelColor = TextDim,
      focusedTextColor = TextLight,
      unfocusedTextColor = TextLight,
      focusedContainerColor = Color(0xFF101010),
      unfocusedContainerColor = Color(0xFF101010)
    ),
    singleLine = true,
    textStyle = TextStyle(fontSize = 14.sp, fontFamily = FontFamily.Monospace),
    keyboardOptions = KeyboardOptions(
      keyboardType = keyboardType,
      imeAction = ImeAction.Done
    ),
    keyboardActions = KeyboardActions(
      onDone = {
        focusManager.clearFocus()
        keyboardController?.hide()
      }
    ),
    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
  )
}
