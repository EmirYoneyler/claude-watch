package com.emir.watchbttest.widgets

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ana ekran widget'ı: başlık + satırlar. Yalnızca [Panel.state] önbelleğini okur. */
class JarvisPanelWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val st = Panel.state(context)
        provideContent {
            Column(
                modifier = GlanceModifier.fillMaxSize().background(Color(0xFF14181F)).padding(12.dp)
            ) {
                Text(
                    st.title,
                    style = TextStyle(color = ColorProvider(Color(0xFFE8EAED)), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                )
                Spacer(GlanceModifier.padding(top = 4.dp))
                if (st.lines.isEmpty()) {
                    Text(
                        "Pano boş. Jarvis'e \"ana ekranıma vize geri sayımını koy\" de.",
                        style = TextStyle(color = ColorProvider(Color(0xFF9AA0A6)), fontSize = 12.sp)
                    )
                }
                st.lines.forEach { l ->
                    Row(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            l.label,
                            style = TextStyle(color = ColorProvider(Color(0xFF9AA0A6)), fontSize = 12.sp)
                        )
                        Spacer(GlanceModifier.width(8.dp))
                        Text(
                            l.value,
                            style = TextStyle(color = ColorProvider(Color(0xFFE8EAED)), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        )
                    }
                }
                if (st.updatedAt > 0) {
                    Spacer(GlanceModifier.padding(top = 4.dp))
                    Text(
                        "güncelleme " + SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date(st.updatedAt)),
                        style = TextStyle(color = ColorProvider(Color(0xFF6B7280)), fontSize = 10.sp)
                    )
                }
            }
        }
    }
}

class JarvisPanelReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = JarvisPanelWidget()
}
