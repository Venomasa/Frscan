package com.frscan.app.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.frscan.app.R
import com.frscan.app.engine.IdCardTemplate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun IdCardFlowSheet(
    frontUri: Uri?,
    backUri: Uri?,
    onScanFront: () -> Unit,
    onScanBack: () -> Unit,
    onPickFrontGallery: () -> Unit,
    onPickBackGallery: () -> Unit,
    onCombine: (template: IdCardTemplate, frontRotationDeg: Int?, backRotationDeg: Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var templateName by rememberSaveable { mutableStateOf(IdCardTemplate.LARGE_A4.name) }
    val template = runCatching { IdCardTemplate.valueOf(templateName) }.getOrDefault(IdCardTemplate.LARGE_A4)
    var frontRotation by rememberSaveable(frontUri?.toString()) { mutableIntStateOf(0) }
    var backRotation by rememberSaveable(backUri?.toString()) { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Badge,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.id_card_sheet_title),
                    style = MaterialTheme.typography.titleLarge
                )
            }
            Text(
                text = stringResource(R.string.id_card_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Layout template choice (Large A4, 1:1 physical ISO ID-1, or Passport ID-3)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.id_card_template),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        IdCardTemplate.LARGE_A4 to R.string.id_template_large,
                        IdCardTemplate.ACTUAL_1_TO_1 to R.string.id_template_actual,
                        IdCardTemplate.PASSPORT_ID3 to R.string.id_template_passport
                    ).forEach { (item, labelRes) ->
                        FilterChip(
                            selected = template == item,
                            onClick = { templateName = item.name },
                            label = { Text(stringResource(labelRes)) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IdSideCard(
                    label = stringResource(R.string.id_front_label),
                    buttonText = if (frontUri == null) stringResource(R.string.scan_front)
                    else stringResource(R.string.retake),
                    uri = frontUri,
                    rotationDeg = frontRotation,
                    onRotate = { frontRotation = (frontRotation + 90) % 360 },
                    onScanClick = onScanFront,
                    onGalleryClick = onPickFrontGallery,
                    modifier = Modifier.weight(1f)
                )
                IdSideCard(
                    label = stringResource(R.string.id_back_label),
                    buttonText = if (backUri == null) stringResource(R.string.scan_back)
                    else stringResource(R.string.retake),
                    uri = backUri,
                    rotationDeg = backRotation,
                    onRotate = { backRotation = (backRotation + 90) % 360 },
                    onScanClick = onScanBack,
                    onGalleryClick = onPickBackGallery,
                    modifier = Modifier.weight(1f)
                )
            }

            Button(
                onClick = {
                    onCombine(
                        template,
                        frontRotation.takeIf { it != 0 },
                        backRotation.takeIf { it != 0 }
                    )
                },
                enabled = frontUri != null && backUri != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.combine_to_a4))
            }
        }
    }
}

@Composable
private fun IdSideCard(
    label: String,
    buttonText: String,
    uri: Uri?,
    rotationDeg: Int,
    onRotate: () -> Unit,
    onScanClick: () -> Unit,
    onGalleryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge
                    )
                    if (uri != null) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (uri != null) {
                    IconButton(
                        onClick = onRotate,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Rotate90DegreesCw,
                            contentDescription = stringResource(R.string.rotate_side),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (uri != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(uri)
                            .diskCachePolicy(CachePolicy.DISABLED)
                            .memoryCacheKey("${uri}_$rotationDeg")
                            .build(),
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { rotationZ = rotationDeg.toFloat() }
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onScanClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    // Two lines so longer labels (Arabic) wrap instead of being cut off
                    Text(
                        text = buttonText,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedIconButton(
                    onClick = onGalleryClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = stringResource(R.string.use_gallery),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
