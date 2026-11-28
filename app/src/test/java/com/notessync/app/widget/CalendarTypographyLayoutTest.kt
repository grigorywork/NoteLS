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
                CompactWidgetPreferences.from(SettingsState()),typography=typography),context,FrameLayout(context))
            layout(root,width,if(scale>1f)520 else 400,context)
            val title=root.findViewById<TextView>(R.id.week_title);contained(title,"week $font/$scale/$density width$width")
            assertTrue(title.contentDescription.toString().contains(first.year.toString()))
            assertTrue(root.findViewById<TextView>(R.id.week_day_0).text.contains("😀 Кириллица"))
            WeeklyWidgetViews.rows.forEach { id ->
                val row=root.findViewById<TextView>(id)
                assertTrue("Date row below widget: $font / $scale",row.bottom<=root.height)
                contained(row,"week $font/$scale/$density width$width")
            }
        }
    }
}
