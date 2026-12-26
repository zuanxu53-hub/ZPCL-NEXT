package dev.zpcl.nextlab

import android.content.Context
import android.view.MotionEvent
import dev.zpcl.nextlab.controls.ControlButton
import androidx.test.core.app.ApplicationProvider
import dev.zpcl.nextlab.controls.ControlLayout
import dev.zpcl.nextlab.controls.ControlStore
import dev.zpcl.nextlab.controls.ActionType
import dev.zpcl.nextlab.controls.TriggerMode
import dev.zpcl.nextlab.controls.Visibility
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ControlStoreTest {
    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ControlStore.rootDir(ctx).deleteRecursively()
    }

    @Test
    fun ensureInitializedCreatesDefaultAndSelectsIt() {
        val entries = ControlStore.list(ctx, ensureDefault = true)
        assertEquals(1, entries.size)
        assertTrue(entries[0].isSupported)
        assertEquals("classic.json", entries[0].file.name)
        assertEquals("classic.json", ControlStore.selectedName(ctx))
        assertTrue(entries[0].buttonCount > 0)
    }

    @Test
    fun migratesLegacySingleLayoutFile() {
        val legacy = File(ControlStore.rootDir(ctx), "layout.json")
        legacy.parentFile?.mkdirs()
        legacy.writeText(ControlLayout(name = "旧版自定义").toJson())

        val entries = ControlStore.list(ctx, ensureDefault = true)
        assertFalse(legacy.exists())
        assertEquals(1, entries.size)
        assertEquals("旧版自定义", entries[0].displayName)
        assertEquals("classic.json", ControlStore.selectedName(ctx))
    }

    @Test
    fun createDuplicateImportAndDeleteWorkflow() {
        ControlStore.list(ctx, ensureDefault = true)

        val empty = ControlStore.createEmpty(ctx, "极简布局")
        assertEquals("极简布局", empty.displayName)
        assertEquals(0, empty.buttonCount)

        val dup = ControlStore.duplicate(ctx, empty)
        assertEquals("极简布局 - 副本", dup.displayName)
        assertTrue(dup.file.name != empty.file.name)

        val imported = ControlStore.importJson(ctx, ControlLayout(name = "导入测试").toJson(), "import.json")
        assertEquals("导入测试", imported.displayName)

        ControlStore.select(ctx, imported.file.name)
        assertEquals(imported.file.name, ControlStore.activeFile(ctx).name)
        assertEquals(empty.file.name, ControlStore.resolveFile(ctx, empty.file.name).name)
        assertEquals(imported.file.name, ControlStore.resolveFile(ctx, "missing.json").name)

        assertTrue(ControlStore.delete(ctx, imported.file))
        assertTrue(ControlStore.selectedName(ctx) != imported.file.name)
    }

    @Test
    fun corruptedJsonRemainsListedAsUnsupportedAndDeletable() {
        ControlStore.list(ctx, ensureDefault = true)
        val broken = File(ControlStore.layoutsDir(ctx), "broken.json")
        broken.writeText("{ not valid json")

        val entries = ControlStore.list(ctx, ensureDefault = false)
        val found = entries.first { it.file.name == "broken.json" }
        assertFalse(found.isSupported)
        assertTrue(ControlStore.delete(ctx, found.file))
        assertTrue(ControlStore.list(ctx, ensureDefault = false).none { it.file.name == "broken.json" })
    }

    @Test(expected = Exception::class)
    fun importRejectsInvalidFormat() {
        ControlStore.importJson(ctx, "{\"format\": \"other\"}", "bad.json")
    }

    @Test fun importFclMapsKeysAndKeepsCurrentLayout() {
        ControlStore.list(ctx, ensureDefault = true)
        val selected = ControlStore.selectedName(ctx)
        val text = """{"name":"FCL","viewGroups":[{"id":"g","name":"移动","viewData":{
            "buttonList":[{"text":"跑","baseInfo":{"sizeType":"ABSOLUTE","absoluteWidth":48,"absoluteHeight":50,
              "xPosition":1000,"yPosition":1000,"visibilityType":"IN_GAME"},
              "event":{"pressEvent":{"autoKeep":true,"outputKeycodes":[29,17]}}},
              {"text":"右键","event":{"clickEvent":{"outputKeycodes":[1002]}}},
              {"event":{"pressEvent":{"outputKeycodes":[9999]}}}],
            "directionList":[{"event":{"upKeycode":[17],"leftKeycode":[30],"sneak":true}}]
        }}]}"""
        val entry = ControlStore.importJson(ctx, text)
        val buttons = ControlLayout.parse(entry.file.readText()).buttons
        assertEquals(11, buttons.size)
        assertTrue(entry.importReport.contains("跳过 1"))
        assertEquals(selected, ControlStore.selectedName(ctx))
        val run = buttons.first()
        assertEquals(setOf(224,26), run.keys())
        assertEquals(TriggerMode.LOCK, run.mode)
        assertEquals(Visibility.IN_GAME, run.visibility)
        assertEquals(-24f, run.ox, 0.01f)
        assertEquals(-25f, run.oy, 0.01f)
        assertEquals(ActionType.MOUSE, buttons[1].action)
        assertEquals(3, buttons[1].mouseButton)
        assertEquals(TriggerMode.TAP, buttons[1].mode)
        assertEquals(setOf(26,4), buttons.first { it.label == "↖" }.keys())
    }

    @Test fun importZlLayersAndJoystick() {
        val text = """{"info":{"name":{"default":"Custom"}},"layers":[
            {"uuid":"top","name":"顶栏","normalButtons":[
              {"text":{"default":"GUI"},"clickEvents":[{"type":"switch_layer","key":"a"},{"type":"switch_layer","key":"b"}]},
              {"clickEvents":[{"type":"launcher_event","key":"GLFW_MOUSE_BUTTON_LEFT"}]}]},
            {"uuid":"a","name":"操作","hide":true,"normalButtons":[
              {"text":{"default":"Jump"},"position":{"x":10000,"y":0},
               "buttonSize":{"type":"dp","widthDp":60,"heightDp":40},
               "clickEvents":[{"type":"key","key":"GLFW_KEY_SPACE"}]}]},
            {"uuid":"b","name":"方向","visibilityType":"in_game","joystickButtons":[{"sizePercentage":3000}]}]}"""
        val entry = ControlStore.importJson(ctx,text)
        val layout = ControlLayout.parse(entry.file.readText())
        assertEquals("Custom", layout.name)
        assertEquals(setOf("操作"), layout.hiddenGroups)
        assertEquals(listOf("顶栏", "操作", "方向"), layout.layers())
        val gui = layout.buttons.first { it.action == ActionType.GROUP }
        assertEquals("操作", gui.target)
        assertEquals(listOf("方向"), gui.additionalTargets)
        assertEquals(1, layout.buttons.last().mouseButton)
        assertEquals(-30f, layout.buttons.single { it.group == "操作" }.ox, 0.01f)
        assertEquals(44, layout.buttons.single { it.group == "操作" }.scancode)
        val stick = layout.buttons.single { it.action == ActionType.STICK }
        assertTrue(layout.inScene(stick, Visibility.IN_GAME))
        assertTrue(!layout.inScene(stick, Visibility.IN_MENU))
        assertEquals(Visibility.ALWAYS, stick.visibility)
        assertEquals(ActionType.STICK, stick.action)
        assertEquals(listOf(26,7), stick.stickKeys[7])
        val hidden = layout.hiddenGroups.toMutableSet()
        gui.changeGroups(hidden)
        assertEquals(setOf("方向"), hidden)
        gui.changeGroups(hidden)
        assertEquals(setOf("操作"), hidden)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedButtonsDoNotBecomeSpace() {
        ControlStore.importJson(ctx, """{"viewGroups":[{"viewData":{"buttonList":[{"text":"unknown"}]}}]}""")
    }

    @Test fun importedRowsKeepOriginalWidthAndKeepTransparentButtonsLegible() {
        val json = """{"buttonStyles":[{"name":"Outline","fillColor":0,"strokeWidth":10,"strokeColor":-12303292}],
          "viewGroups":[{"id":"g","viewData":{"buttonList":[
            {"text":"A","style":"Outline","baseInfo":{"sizeType":"ABSOLUTE","absoluteWidth":100,"xPosition":0},
             "event":{"pressEvent":{"outputKeycodes":[30]}}},
            {"text":"D","style":"Outline","baseInfo":{"sizeType":"ABSOLUTE","absoluteWidth":100,"xPosition":115},
             "event":{"pressEvent":{"outputKeycodes":[32]}}}
          ]}}]}"""
        val buttons = dev.zpcl.nextlab.controls.LayoutImport(800f,450f).convert(org.json.JSONObject(json)).layout.buttons
        assertTrue(buttons[0].opacity >= 40)
        assertEquals(100f, buttons[0].w, 0.01f)
        assertTrue(buttons[1].cx(800f,1f) - buttons[0].cx(800f,1f) >= 100f)
        assertEquals(buttons[0].w, buttons[1].w, 0.01f)
    }

    @Test fun rockerMovesDiagonallyAndReleasesOnCenter() {
        val text = """{"directionStyles":[{"name":"stick","styleType":"ROCKER"}],
          "viewGroups":[{"name":"base","viewData":{"directionList":[{"style":"stick","event":{"upKeycode":[17]}}]}}]}"""
        val button = ControlStore.importJson(ctx, text).layout!!.buttons.single().copy()
        assertEquals(ActionType.STICK, button.action)
        val stick = dev.zpcl.nextlab.controls.Stick()
        val changes = mutableListOf<Int>()
        fun move(x:Float, y:Float) = stick.move(button,x,y) { scan, pressed -> changes += if (pressed) scan else -scan }
        move(0f, -.1f)
        assertTrue(changes.isEmpty())
        move(0f,-1f)
        move(1f,-1f)
        move(2f,0f)
        move(0f,0f)
        assertEquals(listOf(26,7,-26,-7), changes)
    }

    @Test fun hidingMultipleLayersWhileMovingReleasesBothKeys() {
        val stick = ControlButton(action = ActionType.STICK, group = "move", w = 120f, h = 120f)
        val toggle = ControlButton(action = ActionType.GROUP, target = "tab", additionalTargets = listOf("move"), ox = 150f)
        ControlStore.importJson(ctx, ControlLayout("test", mutableListOf(stick, toggle)).toJson())
        val events = mutableListOf<Int>()
        val view = GameTouchControls(ctx)
        view.input = object : GameInput by SdlGameInput {
            override fun key(scancode: Int, keycode: Int, mods: Int, down: Boolean) {
                events += if (down) scancode else -scancode
            }
        }
        view.layout(0, 0, 1200, 800)
        val density = ctx.resources.displayMetrics.density
        fun touch(action: Int, fingers: Int) {
            val points = Array(fingers) { i -> MotionEvent.PointerCoords().apply {
                x = 600f + (if (i == 0) 32f else 150f) * density
                y = 400f - (if (i == 0) 32f else 0f) * density
            } }
            val ids = Array(fingers) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val event = MotionEvent.obtain(0L, 1L, action, fingers, ids, points, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { view.onTouchEvent(event) } finally { event.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN, 1)
        assertEquals(listOf(26,7), events)
        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2)
        assertEquals(listOf(26,7,-7,-26), events)
        touch(MotionEvent.ACTION_CANCEL, 2)
        assertEquals(4, events.size)
    }

    @Test fun layerStackPersistsEmptyLayersAndRetargetsButtons() {
        val toggle = ControlButton(group = "GUI", action = ActionType.GROUP)
        toggle.setTargets(listOf("", "移动"))
        val model = ControlLayout("layers", mutableListOf(toggle, ControlButton(group = "移动"), ControlButton()))
        model.setLayers(listOf("GUI", "移动", "空层", ""))
        model.hiddenGroups.add("")
        model.lockedLayers.add("移动")
        val copy = ControlLayout.parse(model.toJson())
        assertEquals(listOf("GUI", "移动", "空层", ""), copy.layers())
        assertEquals("GUI", copy.buttons.last().group)
        assertEquals(setOf(""), copy.hiddenGroups)
        val control = copy.buttons.last()
        control.changeGroups(copy.hiddenGroups)
        assertEquals(setOf("移动"), copy.hiddenGroups)
        copy.renameLayer("移动", "方向")
        assertTrue("方向" in copy.hiddenGroups && "方向" in copy.lockedLayers)
        assertEquals(setOf("方向", ""), control.targets().toSet())
        copy.removeLayer("方向")
        assertEquals(listOf(""), control.targets())
        copy.renameLayer("", "快捷栏")
        assertEquals(listOf("快捷栏"), control.targets())
        assertEquals(listOf("GUI","空层","快捷栏"), copy.layers())
    }

    @Test fun previewVisibilityNeverChangesSavedLayout() {
        val lower = ControlButton(group = "base")
        val upper = ControlButton(group = "tools")
        val model = ControlLayout("layers", mutableListOf(lower, upper))
        model.hiddenGroups.add("tools")
        val original = model.toJson()
        val view = dev.zpcl.nextlab.controls.EditorView(ctx) { model }
        view.previewLayer("base", false)
        view.previewLayer("tools", true)
        assertFalse(view.visibleInEditor(lower))
        assertTrue(view.visibleInEditor(upper))
        assertEquals(original, model.toJson())
        view.soloLayer = "base"
        assertFalse(view.visibleInEditor(upper))
        view.resetLayerPreview(showAll = true)
        assertTrue(view.visibleInEditor(upper) && view.visibleInEditor(lower))
        assertEquals(original, model.toJson())
        view.resetLayerPreview()
        assertTrue(view.visibleInEditor(lower))
        assertFalse(view.visibleInEditor(upper))
    }

    @Test fun hiddenOrLockedLayersCannotInterceptEditing() {
        val lower = ControlButton(group = "下层")
        val upper = ControlButton(group = "上层")
        val model = ControlLayout("layers", mutableListOf(lower,upper))
        val view = dev.zpcl.nextlab.controls.EditorView(ctx) { model }
        view.layout(0, 0, 1000, 600)
        fun hit(): ControlButton? {
            for (action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                val e = MotionEvent.obtain(0L,1L,action,500f,300f,0)
                try { view.onTouchEvent(e) } finally { e.recycle() }
            }
            return view.selected
        }
        assertEquals(upper, hit())
        model.hiddenGroups.add("上层")
        assertEquals(lower, hit())
        model.lockedLayers.add("下层")
        assertEquals(null, hit())
        view.soloLayer = "上层"
        assertEquals(upper, hit())
        assertEquals(setOf("上层"), model.hiddenGroups)
        view.soloLayer = null
        model.hiddenGroups.clear()
        model.lockedLayers.clear()
        model.setLayers(listOf("下层","上层"))
        assertEquals(lower, hit())
        view.editLayer = "上层"
        assertEquals(upper, hit())
    }

    @Test fun fclDefaultPadKeepsGapsAcrossScreens() {
        val json = """{"directionStyles":[{"name":"Default","buttonStyle":{"interval":50}}],
            "viewGroups":[{"name":"Default","viewData":{"directionList":[{"style":"Default",
            "baseInfo":{"xPosition":50,"yPosition":900,"visibilityType":"IN_GAME",
            "percentageWidth":{"reference":"SCREEN_HEIGHT","size":450}}}]}}]}"""
        val result = dev.zpcl.nextlab.controls.LayoutImport(800f,450f).convert(org.json.JSONObject(json))
        val layout = ControlLayout.parse(result.layout.toJson())
        layout.resizeImported(3600,2000,2f)
        assertEquals(listOf("Default"),layout.layers())
        val left = layout.buttons.single { it.label == "←" }
        val right = layout.buttons.single { it.label == "→" }
        assertEquals(135f,left.w,.01f)
        assertEquals(315f,right.cx(1800f,1f)-left.cx(1800f,1f),.01f)
        assertFalse(layout.inScene(left, Visibility.IN_MENU))
    }

    @Test fun zlSceneAndStickSurviveReload() {
        val json = """{"info":{},"layers":[{"name":"gui"},{"name":"move","visibilityType":"in_game",
            "joystickButtons":[{"sizePercentage":4000}]}]}"""
        val result = dev.zpcl.nextlab.controls.LayoutImport(800f,450f).convert(org.json.JSONObject(json))
        val layout = ControlLayout.parse(result.layout.toJson())
        layout.resizeImported(3600,2000,2f)
        assertEquals(listOf("gui","move"), layout.layers())
        val stick = layout.buttons.single()
        assertEquals(400f,stick.w,.01f)
        assertTrue(layout.inScene(stick,Visibility.IN_GAME))
        assertFalse(layout.inScene(stick,Visibility.IN_MENU))
        stick.visibility = Visibility.IN_MENU
        assertFalse(layout.inScene(stick,Visibility.IN_GAME))
        assertFalse(layout.inScene(stick,Visibility.IN_MENU))
    }

    private fun withImportedButton(json: String, check: (GameTouchControls, MutableList<Int>, (Int) -> Unit) -> Unit) {
        ControlStore.importJson(ctx, json)
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val events = mutableListOf<Int>()
        val view = GameTouchControls(activity.get())
        view.input = object : GameInput by SdlGameInput {
            override fun gameSize(out: IntArray) = false
            override fun grabbed() = 0
            override fun takeWarp(out: FloatArray) = false
            override fun cursorShape() = 0
            override fun textInputActive() = 0
            override fun key(scancode: Int, keycode: Int, mods: Int, down: Boolean) {
                events += if (down) scancode else -scancode
            }
            override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float, glfwMods: Int) {
                events += if (down) button else -button
            }
        }
        activity.get().setContentView(view)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        try {
            check(view, events) { action ->
                val r = view.visibleButtonBounds().single()
                val e = MotionEvent.obtain(0L, 1L, action, r.exactCenterX(), r.exactCenterY(), 0)
                try { view.onTouchEvent(e) } finally { e.recycle() }
            }
        } finally { activity.pause().stop().destroy() }
    }

    @Test fun fclGesturesRemainDistinctAfterReload() {
        withImportedButton("""{"viewGroups":[{"id":"a","name":"main","viewData":{"buttonList":[
            {"text":"special","baseInfo":{"xPosition":500,"yPosition":500},"event":{
            "clickEvent":{"outputKeycodes":[17]},"longPressEvent":{"outputKeycodes":[30]},
            "doubleClickEvent":{"outputKeycodes":[32]}}}]}}]}""") { _, events, touch ->
            val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            fun waitForGesture() = main.idleFor(java.time.Duration.ofMillis(700))
            fun tap() { touch(MotionEvent.ACTION_DOWN); touch(MotionEvent.ACTION_UP) }
            tap()
            tap()
            waitForGesture()
            assertEquals(listOf(7,-7), events)
            events.clear()
            tap()
            waitForGesture()
            assertEquals(listOf(26,-26), events)
            events.clear()
            touch(MotionEvent.ACTION_DOWN)
            waitForGesture()
            assertEquals(listOf(4), events)
            touch(MotionEvent.ACTION_UP)
            touch(MotionEvent.ACTION_DOWN)
            touch(MotionEvent.ACTION_CANCEL)
            waitForGesture()
            assertEquals(listOf(4,-4), events)
        }
    }

    @Test fun zlCompoundChordMouseAndLayersAfterReload() {
        withImportedButton("""{"info":{"name":{"default":"combo"}},"layers":[
            {"uuid":"top","name":"main","normalButtons":[{"text":{"default":"combo"},
            "position":{"x":5000,"y":5000},"clickEvents":[
            {"type":"key","key":"GLFW_KEY_LEFT_CONTROL"},{"type":"key","key":"GLFW_KEY_LEFT_SHIFT"},
            {"type":"key","key":"GLFW_KEY_W"},{"type":"launcher_event","key":"GLFW_MOUSE_BUTTON_RIGHT"},
            {"type":"hide_layer","key":"a"},{"type":"show_layer","key":"b"}]}]},
            {"uuid":"a","name":"alpha"},{"uuid":"b","name":"beta","hide":true}]}""") { view, events, touch ->
            assertEquals(setOf("beta"), view.hiddenLayers())
            touch(MotionEvent.ACTION_DOWN)
            assertEquals(setOf("alpha"), view.hiddenLayers())
            assertEquals(listOf(224,225,26,3), events)
            touch(MotionEvent.ACTION_UP)
            assertEquals(listOf(224,225,26,3,-3,-26,-225,-224), events)
        }
    }

    @Test fun zlForwardLockHonorsThresholdAndReleasesAtCenter() {
        val entry = ControlStore.importJson(ctx, """{"info":{"name":{"default":"lock"}},"layers":[
            {"uuid":"a","name":"walk","joystickButtons":[{"canLock":true,"lockThreshold":0.4,
            "lockEvents":[{"type":"key","key":"GLFW_KEY_LEFT_SHIFT"}]}]}]}""")
        val b = ControlLayout.parse(entry.file.readText()).buttons.single()
        val stick = dev.zpcl.nextlab.controls.Stick()
        val events = mutableListOf<Int>()
        fun move(y: Float) = stick.move(b, 0f, y) { scan, down -> events += if (down) scan else -scan }
        move(-1.35f)
        assertFalse(stick.forwardLocked)
        move(-1.45f)
        assertTrue(stick.forwardLocked)
        move(0f)
        assertFalse(stick.forwardLocked)
        assertEquals(listOf(26,225,-225,-26), events)
    }

    @Test fun zlCompositePanelKeepsInvisibleHitAreaAboveDecoration() {
        val json = """{"editorVersion":12,"layers":[{"name":"panel","uuid":"p","normalButtons":[
            {"text":{"default":"Jump"},"buttonStyle":"base"},
            {"text":{"default":""},"buttonStyle":"clear","clickEvents":[{"type":"key","key":"GLFW_KEY_SPACE"}]}
        ]}],"styles":[{"uuid":"base","lightStyle":{"fontSize":12,"borderWidth":2,"borderColor":4278190080}},
            {"uuid":"clear","lightStyle":{"backgroundColor":0,"contentColor":0}}]}"""
        val buttons = ControlLayout.parse(ControlStore.importJson(ctx, json).file.readText()).buttons
        assertEquals(ActionType.DECORATION, buttons.first().action)
        assertEquals(12, buttons.first().fontSize)
        assertEquals(2f, buttons.first().zlStyle!!.width, 0.01f)
        assertEquals("", buttons.last().label)
        assertEquals(0, buttons.last().opacity)
        assertEquals(44, buttons.last().scancode)
        val view = GameTouchControls(ctx)
        view.layout(0, 0, 1600, 720)
        assertEquals(1, view.visibleButtonBounds().size)
    }

    @Test fun zlInGameSettingsOpensTwoLayersThroughDecoration() {
        val entry = ControlStore.importJson(ctx, """{"editorVersion":12,"layers":[
            {"name":"bar","uuid":"bar","normalButtons":[
            {"text":{"default":"gear"},"visibilityType":"in_game","position":{"x":4132,"y":120},
             "clickEvents":[{"type":"switch_layer","key":"left"},{"type":"show_layer","key":"basic"},
             {"type":"show_layer","key":"settings"}]},
            {"text":{"default":""},"position":{"x":4132,"y":120}}]},
            {"name":"left","uuid":"left"},{"name":"basic","uuid":"basic","hide":true},
            {"name":"settings","uuid":"settings","hide":true}]}""")
        val layout = ControlLayout.parse(entry.file.readText())
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val view = GameTouchControls(activity.get())
        view.input = object : GameInput by SdlGameInput {
            override fun grabbed() = 1
            override fun gameSize(out: IntArray) = false
            override fun takeWarp(out: FloatArray) = false
        }
        activity.get().setContentView(view)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        view.layout(0, 0, 1600, 720)
        assertTrue(view.isInGame())
        val b = layout.buttons.single { it.label == "gear" }
        val d = ctx.resources.displayMetrics.density
        layout.resolveImported(1600f/d, 720f/d)
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(0L,1L,action,b.cx(1600f,d),b.cy(720f,d),0)
            try { view.onTouchEvent(e) } finally { e.recycle() }
        }
        assertFalse("settings" in view.hiddenLayers())
        assertFalse("basic" in view.hiddenLayers())
        assertTrue("left" in view.hiddenLayers())
        activity.pause().stop().destroy()
    }

    @Test fun pojavV4SpecialButtonsAndMargin() {
        val json = """{"version":4,"scaledAt":100,"mControlDataList":[
            {"name":"Keyboard","keycodes":[-1,0,0,0],"width":80,"height":30,
             "dynamicX":"§{margin} * 3 + §{width} * 2","dynamicY":"§{margin}"},
            {"name":"GUI","keycodes":[-2,0,0,0],"dynamicX":"§{right}"},
            {"name":"walk","keycodes":[87,0,0,0],"isSwipeable":true},
            {"name":"SEC","keycodes":[-4,0,0,0],"isToggle":true},
            {"name":"unknown","keycodes":[9999,0,0,0]}]}"""
        val entry = ControlStore.importJson(ctx, json.replace('§','$'))
        val layout = ControlLayout.parse(entry.file.readText())
        assertEquals(4, layout.buttons.size)
        layout.resizeImported(1920,1080,2f)
        val keyboard = layout.buttons.single { it.label=="Keyboard" }
        assertEquals(ActionType.LAUNCHER,keyboard.action)
        assertEquals(412f,keyboard.cx(1920f,2f),0.01f)
        assertEquals(ActionType.TOGGLE,layout.buttons.single { it.label=="GUI" }.action)
        assertEquals(26,layout.buttons.single { it.label=="walk" }.scancode)
        assertEquals(3,layout.buttons.single { it.label=="SEC" }.mouseButton)
        assertEquals(TriggerMode.LOCK,layout.buttons.single { it.label=="SEC" }.mode)
    }

    @Test fun pojavBadFormulaDoesNotDropValidAxis() {
        val json = """{"version":8,"mControlDataList":[{"name":"Tab","keycodes":[258],"width":40,
            "dynamicX":"1/0","dynamicY":"px(20)","height":40}]}"""
        val entry = ControlStore.importJson(ctx, json)
        val layout = ControlLayout.parse(entry.file.readText())
        layout.resizeImported(1600,800,2f)
        val b = layout.buttons.single()
        assertEquals(800f,b.cx(1600f,2f),0.01f)
        assertEquals(80f,b.cy(800f,2f),0.01f)
    }

    @Test fun pojavPositionChordDrawerAndJoystickSurviveReload() {
        val json = """{"version":8,"scaledAt":125,"mControlDataList":[
            {"name":"combo","keycodes":[341,340,87,-4],"width":50,"height":50,
             "dynamicX":"§{right} - px(8)","dynamicY":"(§{screen_height}-§{height}) / 2"}],
            "mDrawerDataList":[{"properties":{"name":"More","width":50,"height":50,"dynamicX":"px(10)","dynamicY":"0"},
            "orientation":"RIGHT","buttonProperties":[{"name":"Tab","keycodes":[258,0,0,0]}]}],
            "mJoystickDataList":[{"name":"walk","width":125,"forwardLock":true,"dynamicY":"§{bottom}"}]}"""
        val entry = ControlStore.importJson(ctx, json.replace('§','$'))
        val layout = ControlLayout.parse(entry.file.readText())
        layout.resizeImported(1600,800,2f)
        val combo = layout.buttons.single { it.label=="combo" }
        assertEquals(1544f,combo.cx(1600f,2f),0.01f)
        assertEquals(400f,combo.cy(800f,2f),0.01f)
        assertEquals(setOf(224,225),combo.keys())
        assertEquals(26,combo.extraActions.first().scancode)
        assertEquals(3,combo.extraActions.last().mouseButton)
        val child = layout.buttons.single { it.label=="Tab" }
        assertEquals(144f,child.cx(1600f,2f),0.01f)
        assertTrue(child.group in layout.hiddenGroups)
        assertTrue(layout.buttons.single { it.action==ActionType.STICK }.stickLockThreshold != null)
        val view = GameTouchControls(ctx)
        view.layout(0,0,1600,800)
        val regions = view.visibleButtonBounds()
        assertTrue(regions === view.visibleButtonBounds())
        assertEquals(3,regions.size)
        view.setHiddenLayers(emptySet())
        assertEquals(4,view.visibleButtonBounds().size)
        view.layout(0,0,2000,800)
        assertTrue(view.visibleButtonBounds().any { it.right == 1992 })
    }
}
