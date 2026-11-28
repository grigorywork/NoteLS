package com.notessync.app.widget

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.RemoteViews
import android.widget.TextView
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.model.WidgetDaySnippet
import com.notessync.app.settings.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=Application::class, qualifiers="ru-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CalendarTypographyLayoutTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun before() {
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        app.getSharedPreferences("settings",0).edit().clear().commit()
        SettingsRepository::class.java.getDeclaredField("instance").apply { isAccessible=true;set(null,null) }
    }
    @After fun after() { AppDatabase.closeInstance();WeeklyWidgetUpdates.stop() }
    private fun context(scale: Float, density: Int): Context = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { fontScale=scale;densityDpi=density })
    private fun apply(views: RemoteViews, context: Context, parent: ViewGroup): View {
        val parcel=Parcel.obtain()
        return try { views.writeToParcel(parcel,0);parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel).apply(context,parent)
        } finally { parcel.recycle() }
    }
    private fun layout(view: View, widthDp: Int, heightDp: Int, context: Context) {
        val density=context.resources.displayMetrics.density
        view.measure(View.MeasureSpec.makeMeasureSpec((widthDp*density).toInt(),View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp*density).toInt(),View.MeasureSpec.EXACTLY))
        view.layout(0,0,view.measuredWidth,view.measuredHeight)
    }
    private fun contained(text: TextView, scenario: String) {
        val parent=text.parent as View
        assertTrue("$scenario: ${text.text}: ${text.top}..${text.bottom} outside parent ${parent.height}",text.top>=0 && text.bottom<=parent.height)
        assertNotNull(text.layout)
        if (text.layout.height>text.height-text.compoundPaddingTop-text.compoundPaddingBottom) {
            println("NATIVE_TEXT_ATTRIBUTES scenario=$scenario size=${text.textSize} spacingExtra=${text.lineSpacingExtra} spacingMultiplier=${text.lineSpacingMultiplier} includePad=${text.includeFontPadding} lineHeight=${text.lineHeight} fontSpacing=${text.paint.fontSpacing} fontMetrics=${text.paint.fontMetricsInt} typefaceStyle=${text.typeface.style} typefaceWeight=${text.typeface.weight} defaultTypeface=${text.typeface==android.graphics.Typeface.DEFAULT} elegant=${text.paint.isElegantTextHeight} textScaleX=${text.textScaleX} letterSpacing=${text.letterSpacing} breakStrategy=${text.breakStrategy} hyphenation=${text.hyphenationFrequency} fallbackSpacing=${text.isFallbackLineSpacing} viewContext=${text.context.javaClass.name} config=${text.resources.configuration} scaledDensity=${text.resources.displayMetrics.scaledDensity} layoutWidth=${text.layout.width} textWidth=${text.width-text.compoundPaddingLeft-text.compoundPaddingRight} maxLines=${text.maxLines}")
            val rebuilt=android.text.StaticLayout.Builder.obtain(text.text,0,text.text.length,android.text.TextPaint(text.paint),text.layout.width)
                .setAlignment(text.layout.alignment).setIncludePad(text.includeFontPadding)
                .setLineSpacing(text.lineSpacingExtra,text.lineSpacingMultiplier).setBreakStrategy(text.breakStrategy)
                .setHyphenationFrequency(text.hyphenationFrequency).setUseLineSpacingFromFallbacks(text.isFallbackLineSpacing)
                .setMaxLines(text.maxLines).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            val defaultPaint=android.text.TextPaint().apply { typeface=android.graphics.Typeface.create(null as String?,android.graphics.Typeface.NORMAL);textSize=text.textSize }
            println("NATIVE_TEXT_REBUILT height=${rebuilt.height} actual=${text.layout.height} defaultMetrics=${defaultPaint.fontMetricsInt} defaultSpacing=${defaultPaint.fontSpacing}")
            val union=android.text.SpannableStringBuilder(text.text)
            for(index in union.lastIndex downTo 0) if(union[index]=='\n') union.replace(index,index+1," ")
            union.append('…')
            val pair=android.text.SpannableStringBuilder(union.toString()).append('\n').append(union.toString())
            for(span in union.getSpans(0,union.length,android.text.style.StyleSpan::class.java)) {
                for(offset in listOf(0,union.length+1)) pair.setSpan(android.text.style.StyleSpan(span.style),union.getSpanStart(span)+offset,union.getSpanEnd(span)+offset,android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            for(flags in listOf(0,android.graphics.Paint.ANTI_ALIAS_FLAG,text.paint.flags)) for(width in listOf(1_000_000,text.layout.width)) {
                val paint=android.text.TextPaint(flags).apply { typeface=android.graphics.Typeface.DEFAULT;textSize=text.textSize;density=text.resources.displayMetrics.density }
                val measured=android.text.StaticLayout.Builder.obtain(pair,0,pair.length,paint,width).setIncludePad(false).setUseLineSpacingFromFallbacks(true).build()
                println("NATIVE_UNION flags=$flags actualFlags=${text.paint.flags} width=$width text=$pair spans=${pair.getSpans(0,pair.length,android.text.style.StyleSpan::class.java).map { "${pair.getSpanStart(it)}..${pair.getSpanEnd(it)} style=${it.style}" }} height=${measured.height} lines=${measured.lineCount} bounds=${(0 until measured.lineCount).map { "${measured.getLineAscent(it)}..${measured.getLineDescent(it)}" }}")
            }
            for(actualPaint in listOf(false,true)) for(strategy in listOf(android.text.Layout.BREAK_STRATEGY_SIMPLE,android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY)) {
                val paint=if(actualPaint) android.text.TextPaint(text.paint) else android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    typeface=android.graphics.Typeface.DEFAULT;textSize=text.textSize;density=text.resources.displayMetrics.density;textLocales=text.resources.configuration.locales
                }
                val measured=android.text.StaticLayout.Builder.obtain(pair,0,pair.length,paint,1_000_000).setIncludePad(false).setUseLineSpacingFromFallbacks(true)
                    .setBreakStrategy(strategy).setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL).build()
                println("NATIVE_ALIGNED actualPaint=$actualPaint strategy=$strategy locales=${paint.textLocales} actualLocales=${text.paint.textLocales} height=${measured.height} bounds=${(0 until measured.lineCount).map { "${measured.getLineAscent(it)}..${measured.getLineDescent(it)}" }}")
            }
            for(index in 0 until text.layout.lineCount) println("NATIVE_TEXT_LINE $index top=${text.layout.getLineTop(index)} bottom=${text.layout.getLineBottom(index)} ascent=${text.layout.getLineAscent(index)} descent=${text.layout.getLineDescent(index)} start=${text.layout.getLineStart(index)} end=${text.layout.getLineEnd(index)}")
        }
        assertTrue("$scenario: ${text.text}: native text layout ${text.layout.height} exceeds ${text.height}",
            text.layout.height<=text.height-text.compoundPaddingTop-text.compoundPaddingBottom)
    }
    @Test fun `actual month factory IPC rows reserve uniform native text height without overlapping next dates`() = runBlocking {
        val first=YearMonth.now().atDay(1);val start=first.minusDays((first.dayOfWeek.value-1).toLong())
        val db=AppDatabase.get(app)
        // Different columns contain wrapped text; an empty final column must not set a shorter next-row offset.
        repeat(42) { index -> if(index%7==5) db.noteDao().upsert(NoteEntity(
            title="Typography visible Кириллица 😀 длинный заголовок",dayKey=start.plusDays(index.toLong()).toEpochDay(),
            isTask=true,isCompleted=true)) }
        for(density in listOf(app.resources.configuration.densityDpi,440).distinct()) for(scale in listOf(1f,1.6f)) for(font in CalendarWidgetFont.entries) {
            val context=context(scale,density)
            SettingsRepository.get(app).setCalendarWidgetTypography(CalendarWidgetTypography(font,CalendarTextSize.LARGE))
            val factory=CalendarFactory(context,Intent());factory.onDataSetChanged()
            val grid=GridView(context).apply {
                numColumns=7;verticalSpacing=(2*resources.displayMetrics.density).toInt()
                adapter=object:BaseAdapter() {
                    override fun getCount()=factory.getCount()
                    override fun getItem(position:Int)=position
                    override fun getItemId(position:Int)=position.toLong()
                    override fun getView(position:Int,convertView:View?,parent:ViewGroup):View =
                        apply(factory.getViewAt(position),context,parent)
                }
            }
            layout(grid,296,420,context)
            assertTrue(grid.childCount>=14)
            val cells=(0 until grid.childCount).map { grid.getChildAt(it) }
            val fixtureTexts=cells.map { it.findViewById<TextView>(R.id.day_entries).text.toString() }
            assertTrue("Actual long Cyrillic/emoji fixture missing: $font / $scale / $density: $fixtureTexts",
                fixtureTexts.any { it.contains("Typography") && it.contains("Кириллица") && it.contains("😀") })
            assertEquals("Uniform rows for $font / $scale / $density: ${cells.map { it.height }}",1,cells.map { it.height }.distinct().size)
            cells.forEach { cell ->
                contained(cell.findViewById(R.id.day_number),"month $font/$scale/$density");contained(cell.findViewById(R.id.day_entries),"month $font/$scale/$density")
            }
            cells.chunked(7).zipWithNext().forEach { (row,next) ->
                assertTrue("Next date row overlaps preview: $font / $scale",row.maxOf { it.bottom }<=next.minOf { it.top })
            }
            factory.onDestroy()
        }
    }
    @Test fun `weekly native caption fits accessible header at minimum width and scaled rows fit a taller widget`() {
        val first=YearMonth.now().atDay(1);val selection=WeekSelection(first,first.toEpochDay())
        val days=mapOf(first.toEpochDay() to WidgetDaySnapshot(listOf(
            WidgetDaySnippet(1,first.toEpochDay(),"😀 Кириллица",true,true,"mint")),1))
        for(density in listOf(app.resources.configuration.densityDpi,440).distinct()) for(scale in listOf(1f,1.6f)) for(font in CalendarWidgetFont.entries) for(width in listOf(272,320)) {
            val context=context(scale,density);val typography=CalendarWidgetTypography(font,CalendarTextSize.LARGE)
            val root=apply(WeeklyWidgetViews.build(context,101,selection,days,
                CompactWidgetPreferences.from(SettingsState()),typography=typography,viewportHeightDp=if(scale>1f)520 else 400,viewportWidthDp=width),context,FrameLayout(context))
            layout(root,width,if(scale>1f)520 else 400,context)
            val title=root.findViewById<TextView>(R.id.week_title);contained(title,"week $font/$scale/$density width$width")
            assertTrue(title.contentDescription.toString().contains(first.year.toString()))
            assertTrue(root.findViewById<TextView>(R.id.week_day_0).text.contains("😀 Кириллица"))
            WeeklyWidgetViews.rows.forEach { id ->
                val row=root.findViewById<TextView>(id)
                assertTrue("Date row below widget: $font / $scale",row.bottom<=root.height)
                if(font==CalendarWidgetFont.DEFAULT && scale==1.6f && density==160 && width==272)
                    println("NATIVE_ROW_FIT maxLines=${row.maxLines} actualHeight=${row.layout.height} available=${row.height-row.compoundPaddingTop-row.compoundPaddingBottom} text=${row.text}")
                contained(row,"week $font/$scale/$density width$width")
            }
        }
    }
    @Test fun `weekly resize restores two lines while compact preview preserves native font spans literal text and full accessible date`() {
        val context=context(1.6f,440);val first=java.time.LocalDate.of(2026,11,23)
        val selection=WeekSelection(first,first.toEpochDay())
        val title="😀 Кириллица %1"+'$'+"s"
        val days=mapOf(first.toEpochDay() to WidgetDaySnapshot(listOf(
            WidgetDaySnippet(1,first.toEpochDay(),title,true,true,"mint")),1))
        val typography=CalendarWidgetTypography(CalendarWidgetFont.MONO,CalendarTextSize.LARGE)
        val prefs=CompactWidgetPreferences.from(SettingsState(widgetColoredTasks=true))
        val small=WeeklyWidgetViews.build(context,101,selection,days,prefs,typography=typography,viewportHeightDp=400)
        val root=apply(small,context,FrameLayout(context));layout(root,272,400,context)
        val row=root.findViewById<TextView>(R.id.week_day_0)
        val nativeSize=row.textSize
        assertEquals(1,row.maxLines);assertFalse(row.text.contains('\n'));assertTrue(row.text.contains(title));assertTrue(row.text.contains("23.11"))
        assertTrue(row.contentDescription.toString().contains("23.11.2026"));contained(row,"compact realemoji")
        fun spans() {
            val text=row.text as android.text.Spanned
            assertTrue(text.getSpans(0,text.length,android.text.style.StyleSpan::class.java).isNotEmpty())
            val strike=text.getSpans(0,text.length,android.text.style.StrikethroughSpan::class.java).single()
            assertEquals(text.toString().indexOf("☑"),text.getSpanStart(strike));assertEquals(text.length,text.getSpanEnd(strike))
            val divider=text.toString().indexOf('\n').takeIf { it>=0 } ?: text.toString().indexOf(" · ")
            val bold=text.getSpans(0,text.length,android.text.style.StyleSpan::class.java).single()
            assertEquals(0,text.getSpanStart(bold));assertEquals(divider,text.getSpanEnd(bold))
            val colors=text.getSpans(0,text.length,android.text.style.ForegroundColorSpan::class.java)
            assertTrue(colors.any { text.getSpanStart(it)==0 && text.getSpanEnd(it)==divider })
            assertTrue(colors.any { text.getSpanStart(it)==text.toString().indexOf("☑") &&
                text.getSpanEnd(it)==text.length && it.foregroundColor==0xff81c784.toInt() })
            assertEquals(listOf("monospace"),text.getSpans(0,text.length,android.text.style.TypefaceSpan::class.java).map { it.family })
        }
        spans()
        val expanded=WeeklyWidgetViews.build(context,101,selection,days,prefs,typography=typography,viewportHeightDp=800)
        expanded.reapply(context,root);layout(root,272,800,context)
        assertEquals(2,row.maxLines);assertTrue(row.text.contains('\n'));assertTrue(row.text.contains(title));assertTrue(row.text.contains("23.11"))
        assertEquals(nativeSize,row.textSize,.001f);contained(row,"expanded realemoji");spans()
        small.reapply(context,root);layout(root,272,400,context)
        assertEquals(1,row.maxLines);assertEquals(nativeSize,row.textSize,.001f);contained(row,"compact again");spans()
    }

}
