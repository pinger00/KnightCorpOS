package ai.flow.app;

import ai.flow.app.CalibrationScreens.CalibrationInfo;
import ai.flow.app.helpers.Utils;
import ai.flow.common.ParamsInterface;
import ai.flow.common.SystemUtils;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.FitViewport;

import static ai.flow.app.FlowUI.getPaddedButton;


public class SettingsScreen extends ScreenAdapter {
    /** Dual camera state when the app (process) started: what the camera and the model are really using. */
    static Boolean DUAL_AT_START = null;
    private PreflightScreen preflightScreen;

    FlowUI appContext;
    ParamsInterface params = ParamsInterface.getInstance();
    Stage stage;
    TextButton buttonDevice, buttonCalibrate, buttonCalibrateExtrinsic,
            buttonTraining, buttonPowerOff, buttonReboot, buttonSoftware,
            buttonUninstall, buttonToggle, buttonCheckUpdate, buttonLogOut;
    ImageButton closeButton;
    /** 2.12: mismo fichero que CameraManager.FOCO_FIJO (sin él, autoenfoque como la 1.82). */
    static final java.io.File FOCO_FIJO = new java.io.File("/sdcard/flowpilot/foco-fijo");
    TextButton modeloActual, modeloScarab, RafagasToggle, CruceroToggle, SoloMiraToggle, CruceroRapidoToggle, CurvasToggle, CentradoAutoToggle, FocoFijoToggle, RodarToggle, MiradaToggle, FPToggle, AdaptiveCaptureToggle, DualCamToggle, LDWToggle, RHDToggle, MetricToggle,
            recordDriverCamToggle, lanelessToggle, disengageAccToggle;

    SpriteBatch batch;
    Table rootTable, settingTable, scrollTable, currentSettingTable;
    Texture lineTex = Utils.getLineTexture(700, 1, Color.WHITE);
    ScrollPane scrollPane;
    Dialog dialog;
    Label modeloLabel;

    public void addKeyValueTable(Table table, String key, String value, boolean addLine) {
        table.add(new Label(ai.flow.common.Idioma.t(key), appContext.skin, "default-font", "white")).left().pad(30);
        table.add(new Label(value, appContext.skin, "default-font", "white")).right().pad(30);
        if (addLine) {
            table.row();
            table.add(new Image(lineTex)).colspan(2).pad(10, 0, 10, 0).height(1);
            table.row();
        }
    }

    public void addKeyValueTable(Table table, String key, Button value, boolean addLine) {
        table.add(new Label(ai.flow.common.Idioma.t(key), appContext.skin, "default-font", "white")).left().pad(30);
        table.add(value).right().pad(30);
        if (addLine) {
            table.row();
            table.add(new Image(lineTex)).colspan(2).pad(10, 0, 10, 0).height(1);
            table.row();
        }
        else
            table.row();
    }

    public void fillDeviceSettings(){
        currentSettingTable.clear();
        String dongleID = params.exists("DongleId") ? params.getString("DongleId") : "N/A";
        addKeyValueTable(currentSettingTable, "Dongle ID", dongleID, true);
        String deviceManufacturer = params.exists("DeviceManufacturer") ? params.getString("DeviceManufacturer") : "";
        addKeyValueTable(currentSettingTable, "Device Manufacturer", deviceManufacturer, true);
        String deviceModel = params.exists("DeviceModel") ? params.getString("DeviceModel") : "";
        addKeyValueTable(currentSettingTable, "Device Name", deviceModel, true);
        addKeyValueTable(currentSettingTable, "Reset Intrinsic Calibration", buttonCalibrate, true);
        addKeyValueTable(currentSettingTable, "Reset Extrinsic Calibration", buttonCalibrateExtrinsic, true);
        currentSettingTable.add(buttonReboot).pad(20);
        currentSettingTable.add(buttonPowerOff).pad(20);
    }

    public void fillSoftwareSettings(){
        currentSettingTable.clear();
        String version = "PrexPilot " + System.getProperty("prexpilot.version", "");
        addKeyValueTable(currentSettingTable, "Version", version, true);


        String branch = params.exists("GitBranch") ? params.getString("GitBranch") : "";
        addKeyValueTable(currentSettingTable, "Git Branch", branch, true);

        String commit = params.exists("GitCommit") ? params.getString("GitCommit").substring(0, 10) : "";
        addKeyValueTable(currentSettingTable, "Git Commit", commit, true);

        addKeyValueTable(currentSettingTable, "Device Type", SystemUtils.getPlatform(), true);
        addKeyValueTable(currentSettingTable, "Desinstalar PrexPilot", buttonUninstall, false);
    }

    public void fillToggleSettings(){
        currentSettingTable.clear();
        // Leave the persistent dashcam REC overlay clear of the first action.
        currentSettingTable.add().colspan(2).height(100).row();
        TextButton preflight=getPaddedButton("ABRIR",appContext.skin,5);
        preflight.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){if(preflightScreen==null)preflightScreen=new PreflightScreen(appContext);appContext.setScreen(preflightScreen);}});
        addKeyValueTable(currentSettingTable,"Pruebas previas",preflight,true);
        addKeyValueTable(currentSettingTable, "Activar PrexPilot (al reabrir)", FPToggle, true);
        // Olvidar el desvío y la relación aprendidos; se aplica en cuanto NAP no dirige.
        final TextButton olvidar=getPaddedButton("BORRAR",appContext.skin,5);
        olvidar.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){ai.flow.common.nap.NapLoop.olvidarParamsd();olvidar.setText(ai.flow.common.Idioma.t("HECHO"));}});
        addKeyValueTable(currentSettingTable,"Aprendizaje del volante",olvidar,true);
        // Volver al volante bueno (+0,12°), lo mismo que «PREX, reset».
        final TextButton bueno=getPaddedButton("RESET",appContext.skin,5);
        bueno.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){ai.flow.common.nap.NapLoop.restaurarParamsd("Opciones");bueno.setText(ai.flow.common.Idioma.t("HECHO"));}});
        addKeyValueTable(currentSettingTable,"Volante al valor bueno (+0,12°)",bueno,true);
        // 2.14: «PREX, calibra»: medir el volante recto con el GPS (unos minutos de recta a más de 50 km/h).
        final TextButton calibra=getPaddedButton("CALIBRAR",appContext.skin,5);
        calibra.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){ai.flow.common.nap.NapLoop.calibrarVolante("Opciones");calibra.setText(ai.flow.common.Idioma.t("EN MARCHA"));}});
        addKeyValueTable(currentSettingTable,"Calibrar el volante con el GPS",calibra,true);
        // La sombra pasa aquí desde el menú lateral; fuera las opciones heredadas de flowpilot y las pruebas viejas
        // (captura adaptativa, doble cámara, LDW, mano derecha, métrico, cámara del conductor, sin líneas). 2.07.
        if (ai.flow.common.nap.NapLoop.ENABLED) {
            CruceroToggle.setChecked(ai.flow.common.nap.NapLoop.crucero());
            addKeyValueTable(currentSettingTable, "Crucero adaptativo", CruceroToggle, false);
        }
        // Fuera «solo mira» (746 de 754 toques movieron la velocidad), «rápido» (ahora es el modo normal), «Curvas» (sigue
        // grabando si ya estaba encendida) y «Ráfagas NPU» (analizadas el). Los números son las pruebas que faltan, por orden.
        // Fuera «Centrado (graba)» y «Sombra de NAP (graba)».
        // OJO: títulos de más de ~40 letras sacan TODOS los interruptores de la pantalla (pasó de la 2.24 a la 2.27).
        CentradoAutoToggle.setChecked(ai.flow.common.nap.NapCentrado.auto());
        addKeyValueTable(currentSettingTable, "1 · Centrado automático", CentradoAutoToggle, false);
        FocoFijoToggle.setChecked(FOCO_FIJO.exists());
        addKeyValueTable(currentSettingTable, "2 · Foco fijo lluvia (al reabrir)", FocoFijoToggle, false);
        RodarToggle.setChecked(ai.flow.modeld.RodarGravedad.activo());
        addKeyValueTable(currentSettingTable, "3 · Corregir inclinación del móvil", RodarToggle, false);
        MiradaToggle.setChecked(ai.flow.common.nap.NapMirada.activo());
        addKeyValueTable(currentSettingTable, "Mirada (foto al soltarse)", MiradaToggle, false);
        // Los dos modelos a la vista, con el elegido en azul.
        pintarModelo();
        Table modelos = new Table();
        modelos.add(modeloLabel).left().expandX();
        modelos.add(modeloActual).padRight(15);
        modelos.add(modeloScarab);
        currentSettingTable.add(modelos).colspan(2).width(760).left().pad(30).row();
        //addKeyValueTable(currentSettingTable, "Disengage on Accelerator Pedal", disengageAccToggle, false);
    }

    /** El elegido en azul; si aún no es el que está en marcha, lo dice la propia fila. */
    void pintarModelo() {
        boolean scarab = ai.flow.common.ModeloElegido.pedido();
        modeloActual.setChecked(!scarab);
        modeloScarab.setChecked(scarab);
        modeloLabel.setText(ai.flow.common.Idioma.t(ai.flow.common.ModeloElegido.etiqueta()));   // Ya en uso, no es prueba pendiente
    }

    private TextButton botonModelo(String texto, boolean scarab) {
        TextButton b = new TextButton(ai.flow.common.Idioma.t(texto), appContext.skin, "toggle");
        b.setProgrammaticChangeEvents(false);
        b.getLabel().setFontScale(.82f);   // con la letra entera no caben los dos junto al título
        b.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                ai.flow.common.ModeloElegido.pedir(scarab);
                pintarModelo();
            }
        });
        return b;
    }

    static String rafagasTexto() {
        Boolean a = ai.flow.modeld.RafagasNpu.alArrancar;
        return (a == null || a == ai.flow.modeld.RafagasNpu.pedido()) ? "  " : ai.flow.common.Idioma.t(" cambio pendiente: reinicia app ");
    }

    public SettingsScreen(FlowUI appContext) {
        this.appContext = appContext;

        stage = new Stage(new FitViewport(1280, 720));
        batch = new SpriteBatch();

        rootTable = new Table();
        rootTable.setFillParent(true);

        settingTable = new Table();
        scrollTable = new Table();
        currentSettingTable = new Table();

        rootTable.add(settingTable);
        rootTable.add(scrollTable).pad(10).padLeft(20);

        scrollPane = new ScrollPane(currentSettingTable);
        scrollPane.setSmoothScrolling(true);
        scrollTable.add(scrollPane);
        scrollTable.setBackground(Utils.createRoundedRectangle(800, 700, 20, new Color(0.18f, 0.18f, 0.18f, 0.8f)));

        closeButton = Utils.getImageButton("selfdrive/assets/icons/icon_close.png");
        closeButton.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                appContext.setScreen(appContext.onRoadScreen);
            }
        });
        closeButton.setColor(1, 1, 1, 0.7f);
        settingTable.add(closeButton).align(Align.left).padLeft(100).padBottom(70).size(70);
        settingTable.row();

        buttonDevice = getPaddedButton("Device", appContext.skin, "no-bg-bold", 5);
        buttonDevice.setChecked(true);
        buttonDevice.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                fillDeviceSettings();
            }
        });
        settingTable.add(buttonDevice).pad(10).align(Align.right);
        settingTable.row();

        buttonSoftware = getPaddedButton("Software", appContext.skin, "no-bg-bold", 5);
        buttonSoftware.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                fillSoftwareSettings();
            }
        });
        settingTable.add(buttonSoftware).pad(10).align(Align.right);
        settingTable.row();

        buttonToggle = getPaddedButton("Opciones", appContext.skin, "no-bg-bold", 5);
        buttonToggle.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                fillToggleSettings();
            }
        });
        settingTable.add(buttonToggle).pad(10).align(Align.right);
        settingTable.row();

        buttonCalibrate = getPaddedButton("RESET", appContext.skin, 5);
        buttonCalibrate.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                appContext.setScreen(new CalibrationInfo(appContext,true));
            }
        });

        buttonCalibrateExtrinsic = getPaddedButton("RESET", appContext.skin, 5);
        buttonCalibrateExtrinsic.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                params.putBool("ResetExtrinsicCalibration", true);
            }
        });

        buttonTraining = getPaddedButton("REVIEW", appContext.skin, 5);
        buttonTraining.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                appContext.setScreen(new TrainingScreen(appContext));
            }
        });

        buttonCheckUpdate = getPaddedButton("CHECK", appContext.skin, 5);
        buttonCheckUpdate.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
            }
        });

        buttonLogOut = getPaddedButton("LOG OUT", appContext.skin, 5);
        buttonLogOut.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                dialog = new Dialog("confirm", appContext.skin) {
                            public void result(Object obj) {
                                if (obj.equals(true)) {
                                    params.deleteKey("UserID");
                                    params.deleteKey("UserToken");
                                    dialog.hide();
                                }
                            }
                        };
                dialog.text("Are you sure ?");
                dialog.button(getPaddedButton("Yes", appContext.skin, 5), true);
                dialog.button(getPaddedButton("No", appContext.skin, "blue", 5), false);
                dialog.getContentTable().pad(20);
                dialog.show(stage);
            }
        });


        // 1.57: sin root no se puede reiniciar ni apagar el teléfono; reinician o cierran PrexPilot (ai.flow.common.AppControl).
        buttonReboot = getPaddedButton("Reiniciar app", appContext.skin, 5);
        buttonReboot.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                String why = ai.flow.common.AppControl.run(true);
                if (why != null) buttonReboot.setText(ai.flow.common.Idioma.t(why));
            }
        });

        buttonPowerOff = getPaddedButton("Cerrar app", appContext.skin, "critical", 5);
        buttonPowerOff.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                String why = ai.flow.common.AppControl.run(false);
                if (why != null) buttonPowerOff.setText(ai.flow.common.Idioma.t(why));
            }
        });

        buttonUninstall = getPaddedButton("UNINSTALL", appContext.skin, "critical", 5);
        buttonUninstall.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
            }
        });

        // 1.76.
        modeloLabel = new Label(ai.flow.common.Idioma.t("Modelo"), appContext.skin, "default-font", "white");
        modeloActual = botonModelo(" Actual (conduce) ", false);
        modeloScarab = botonModelo(" Scarab (1.0) ", true);

        // Encender/apagar las ráfagas para la NPU (solo graban; quien conduce sigue siendo la GPU).
        RafagasToggle = new TextButton("  ", appContext.skin, "toggle");
        RafagasToggle.setChecked(ai.flow.modeld.RafagasNpu.pedido());
        RafagasToggle.setText(rafagasTexto());
        RafagasToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                ai.flow.modeld.RafagasNpu.pedir(RafagasToggle.isChecked());
                RafagasToggle.setText(rafagasTexto());
            }
        });

        //TODO: Get better toggle buttons.
        SoloMiraToggle = new TextButton("  ", appContext.skin, "toggle");
        SoloMiraToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (SoloMiraToggle.isChecked() != ai.flow.common.nap.NapLoop.cruceroSoloMira()) ai.flow.common.nap.NapLoop.setCruceroSoloMira(SoloMiraToggle.isChecked());
            }
        });
        CruceroRapidoToggle = new TextButton("  ", appContext.skin, "toggle");
        CruceroRapidoToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (CruceroRapidoToggle.isChecked() != ai.flow.common.nap.NapCrucero.rapido()) ai.flow.common.nap.NapCrucero.rapido(CruceroRapidoToggle.isChecked());
            }
        });
        RodarToggle = new TextButton("  ", appContext.skin, "toggle");
        RodarToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (RodarToggle.isChecked() != ai.flow.modeld.RodarGravedad.activo()) ai.flow.modeld.RodarGravedad.activar(RodarToggle.isChecked());
            }
        });
        FocoFijoToggle = new TextButton("  ", appContext.skin, "toggle");
        FocoFijoToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                try { if (FocoFijoToggle.isChecked()) FOCO_FIJO.createNewFile(); else FOCO_FIJO.delete(); }
                catch (Exception e) { System.out.println("PREXPILOT foco fijo: " + e); }
            }
        });
        CurvasToggle = new TextButton("  ", appContext.skin, "toggle");
        CurvasToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (CurvasToggle.isChecked() != ai.flow.common.nap.NapCurvas.activo()) ai.flow.common.nap.NapCurvas.activar(CurvasToggle.isChecked());
            }
        });
        CentradoAutoToggle = new TextButton("  ", appContext.skin, "toggle");
        CentradoAutoToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (CentradoAutoToggle.isChecked() != ai.flow.common.nap.NapCentrado.auto()) ai.flow.common.nap.NapCentrado.activarAuto(CentradoAutoToggle.isChecked());
            }
        });
        MiradaToggle = new TextButton("  ", appContext.skin, "toggle");
        MiradaToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (MiradaToggle.isChecked() != ai.flow.common.nap.NapMirada.activo()) ai.flow.common.nap.NapMirada.activar(MiradaToggle.isChecked());
            }
        });
        CruceroToggle = new TextButton("  ", appContext.skin, "toggle");
        CruceroToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                if (CruceroToggle.isChecked() != ai.flow.common.nap.NapLoop.crucero()) ai.flow.common.nap.NapLoop.setCrucero(CruceroToggle.isChecked(), "Opciones");
            }
        });
        FPToggle = new TextButton("  ", appContext.skin, "toggle");
        FPToggle.setChecked(params.exists("FlowpilotEnabledToggle") && params.getBool("FlowpilotEnabledToggle"));
        FPToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                params.putBool("FlowpilotEnabledToggle", FPToggle.isChecked());
            }
        });

        // PrexPilot: the ultra-wide feeds the model's wide view (big_img). The camera and the model read the
        // switch when they start, as a file both can see: it takes effect on reopening.
        final java.io.File syncFlag = new java.io.File("/sdcard/flowpilot/amplia-20hz");
        final java.io.File dualFlag = new java.io.File("/sdcard/flowpilot/doble-camara");
        DUAL_AT_START = ai.flow.modeld.ModelExecutorF2.dualRequestedAtStart();
        DualCamToggle = new TextButton("  ", appContext.skin, "toggle");
        DualCamToggle.setChecked(dualFlag.isFile());
        DualCamToggle.setText((DualCamToggle.isChecked() == DUAL_AT_START && (!DualCamToggle.isChecked() || ai.flow.modeld.ModelExecutorF2.wide20RequestedAtStart())) ? "  " : ai.flow.common.Idioma.t(" cambio pendiente: reinicia app "));
        DualCamToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                try {
                    if (DualCamToggle.isChecked()) { syncFlag.createNewFile(); dualFlag.createNewFile(); }
                    else { dualFlag.delete(); syncFlag.delete(); }
                    // It only takes effect when the app reopens (the driver turned it back on at the charger and
                    // drove home on one camera without knowing). Say so on the switch itself.
                    DualCamToggle.setText((DualCamToggle.isChecked() == DUAL_AT_START && (!DualCamToggle.isChecked() || ai.flow.modeld.ModelExecutorF2.wide20RequestedAtStart())) ? "  " : ai.flow.common.Idioma.t(" cambio pendiente: reinicia app "));
                } catch (Exception e) {
                    System.out.println("PREXPILOT: no se pudo cambiar la doble cámara: " + e);
                }
            }
        });

        final java.io.File adaptiveFlag = new java.io.File("/sdcard/flowpilot/captura-adaptativa-prueba");
        AdaptiveCaptureToggle = new TextButton("  ", appContext.skin, "toggle");
        AdaptiveCaptureToggle.setChecked(adaptiveFlag.isFile());
        AdaptiveCaptureToggle.setText(AdaptiveCaptureToggle.isChecked() == ai.flow.modeld.ModelExecutorF2.adaptiveCaptureAtStart() ? "  " : ai.flow.common.Idioma.t(" pendiente: reabre app "));
        AdaptiveCaptureToggle.addListener(new ChangeListener() {
            @Override public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                try {
                    boolean wanted=AdaptiveCaptureToggle.isChecked();
                    if(wanted) { if(!adaptiveFlag.isFile() && !adaptiveFlag.createNewFile()) throw new java.io.IOException("No se pudo guardar"); }
                    else if(adaptiveFlag.exists() && !adaptiveFlag.delete()) throw new java.io.IOException("No se pudo borrar");
                    AdaptiveCaptureToggle.setText(wanted == ai.flow.modeld.ModelExecutorF2.adaptiveCaptureAtStart() ? "  " : ai.flow.common.Idioma.t(" pendiente: reabre app "));
                } catch(Exception e) { AdaptiveCaptureToggle.setText(ai.flow.common.Idioma.t(" error al guardar ")); System.out.println("PREXPILOT captura adaptativa: " + e); }
            }
        });

        LDWToggle = new TextButton("  ", appContext.skin, "toggle");
        LDWToggle.setChecked(params.exists("IsLdwEnabled") && params.getBool("IsLdwEnabled"));
        LDWToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                params.putBool("IsLdwEnabled", LDWToggle.isChecked());
            }
        });

        RHDToggle = new TextButton("  ", appContext.skin, "toggle");
        RHDToggle.setChecked(params.exists("IsRHD") && params.getBool("IsRHD"));
        RHDToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                params.putBool("IsRHD", RHDToggle.isChecked());
            }
        });

        MetricToggle = new TextButton("  ", appContext.skin, "toggle");
        MetricToggle.setChecked(params.exists("IsMetric") && params.getBool("IsMetric"));
        MetricToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                params.putBool("IsMetric", MetricToggle.isChecked());
                appContext.onRoadScreen.isMetric = MetricToggle.isChecked();
            }
        });

        recordDriverCamToggle = new TextButton("  ", appContext.skin, "toggle");
        recordDriverCamToggle.setChecked(params.exists("RecordFront") && params.getBool("RecordFront"));
        recordDriverCamToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
            }
        });

        lanelessToggle = new TextButton("  ", appContext.skin, "toggle");
        lanelessToggle.setChecked(params.exists("EndToEndToggle") && params.getBool("EndToEndToggle"));
        lanelessToggle.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
                params.putBool("EndToEndToggle", lanelessToggle.isChecked());
            }
        });

//        disengageAccToggle = new TextButton("  ", appContext.skin, "toggle");
//        disengageAccToggle.setChecked(params.exists("DisengageOnAccelerator") && params.getBool("DisengageOnAccelerator"));
//        disengageAccToggle.addListener(new ChangeListener() {
//            @Override
//            public void changed(ChangeListener.ChangeEvent event, Actor actor) {
//                params.putBool("DisengageOnAccelerator", disengageAccToggle.isChecked());
//            }
//        });

        fillDeviceSettings();

        ButtonGroup buttonGroup = new ButtonGroup(buttonDevice, buttonSoftware, buttonToggle);
        buttonGroup.setMaxCheckCount(1);
        buttonGroup.setUncheckLast(true);

        stage.addActor(rootTable);
    }

    @Override
    public void show() {
        Gdx.input.setInputProcessor(stage);
    }

    @Override
    public void render(float delta) {
        Gdx.gl.glClearColor(.0f, .0f, .0f, 1.0f);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        // Por voz o por el doble tirón el adaptativo cambia sin pasar por aquí; el botón lo sigue. Sin disparar su
        // ChangeListener (que volvería a llamar a setCrucero).
        if (CruceroToggle != null && CruceroToggle.isChecked() != ai.flow.common.nap.NapLoop.crucero()) {
            CruceroToggle.setProgrammaticChangeEvents(false);
            CruceroToggle.setChecked(ai.flow.common.nap.NapLoop.crucero());
            CruceroToggle.setProgrammaticChangeEvents(true);
        }

        stage.act(Gdx.graphics.getDeltaTime());
        stage.draw();
    }

    public void resize(int width, int height) {
        stage.getViewport().update(width, height);
    }

    public void hide() {
        Gdx.input.setInputProcessor(null);
    }

    @Override
    public void dispose() {
        Gdx.input.setInputProcessor(null);
        if(preflightScreen!=null)preflightScreen.dispose();
        stage.dispose();
    }
}
