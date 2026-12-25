package ai.flow.app;

import ai.flow.common.PreflightChecks;
import com.badlogic.gdx.*;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.scenes.scene2d.*;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.viewport.FitViewport;
import static ai.flow.app.FlowUI.getPaddedButton;

/** Manual diagnostic sequence. UI never authorizes an actuation step. */
public final class PreflightScreen extends ScreenAdapter {
    private final FlowUI app;
    private final Stage stage=new Stage(new FitViewport(1280,720));
    private final Label[] steps=new Label[3];
    private final Label status,report;
    private final TextButton begin,automatic,cancel;
    private PreflightChecks.View previous;
    private boolean leaving;
    private void refresh(Actor a){
        if(a instanceof com.badlogic.gdx.scenes.scene2d.utils.Layout)((com.badlogic.gdx.scenes.scene2d.utils.Layout)a).invalidate();
        if(a instanceof Group)for(Actor child:((Group)a).getChildren())refresh(child);
    }
    public PreflightScreen(FlowUI app){
        this.app=app;Table root=new Table();root.setFillParent(true);root.pad(15);
        Table content=new Table();
        Label title=new Label(ai.flow.common.Idioma.t("Pruebas previas"),app.skin);content.add(title).left().padBottom(8).row();
        Label help=new Label(ai.flow.common.Idioma.t("Capturas sin actuación sobre el coche. Úsalas con el coche estacionado.\nEl registro CAN normal se mantiene durante el ensayo."),app.skin);help.setWrap(true);
        help.setFontScale(.75f);content.add(help).width(1160).left().padBottom(8).row();
        for(int i=0;i<3;i++){steps[i]=new Label("",app.skin);steps[i].setFontScale(.85f);content.add(steps[i]).left().pad(4).row();}
        status=new Label("",app.skin);status.setFontScale(.8f);status.setWrap(true);content.add(status).width(1160).left().pad(6).row();
        report=new Label("",app.skin);report.setWrap(true);report.setFontScale(.65f);content.add(report).width(1160).left().pad(4).row();
        // The complete finite sequence fits on one page. Avoid ScrollPane's
        // cached culling after labels change during retry/new-session updates.
        root.add(content).grow().row();
        automatic=getPaddedButton("Avanzar automáticamente",app.skin,"toggle",5);automatic.setChecked(true);
        root.add(automatic).left().pad(8).row();
        Table buttons=new Table();begin=getPaddedButton("Iniciar",app.skin,12);cancel=getPaddedButton("Cancelar",app.skin,12);
        TextButton back=getPaddedButton("Volver",app.skin,12);buttons.add(begin).pad(12);buttons.add(cancel).pad(12);buttons.add(back).pad(12);root.add(buttons).left();
        begin.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){
            PreflightChecks.View v=PreflightChecks.view();if(v.phase.equals("paused"))PreflightChecks.resume(automatic.isChecked());else PreflightChecks.start(automatic.isChecked());
        }});
        cancel.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){PreflightChecks.cancel();}});
        back.addListener(new ClickListener(){public void clicked(InputEvent e,float x,float y){
            if(PreflightChecks.view().busy){leaving=true;PreflightChecks.cancel();}else app.setScreen(app.settingsScreen);
        }});stage.addActor(root);
    }
    public void show(){leaving=false;previous=null;Gdx.input.setInputProcessor(stage);}
    public void render(float delta){
        PreflightChecks.View v=PreflightChecks.view();
        if(leaving&&!v.busy){app.setScreen(app.settingsScreen);return;}
        if(previous!=v){
            String[] names={"1. Estado del teléfono y opciones","2. Panda y señales CAN (30 s)","3. Cámara y modelo (10 s)"};
            for(int i=0;i<3;i++)steps[i].setText(ai.flow.common.Idioma.t(names[i]+" · "+(i<v.completed?"Guardada":v.busy&&i==v.step-1?"En curso":"Pendiente")));
            String detalle=ai.flow.common.Idioma.t(v.detail);status.setText(detalle.length()>150?detalle.substring(0,147)+"…":detalle);
            String shortReport=v.report;int cut=shortReport.indexOf("pruebas-previas/");if(cut>=0)shortReport=shortReport.substring(cut+16);
            report.setText(v.report.isEmpty()?"":ai.flow.common.Idioma.t("Informe en Descargas / prexpilot / pruebas-previas")+"\n"+shortReport);
            begin.setDisabled(v.busy);cancel.setDisabled(!v.busy&&!v.phase.equals("paused"));automatic.setDisabled(v.busy);
            begin.setText(ai.flow.common.Idioma.t(v.phase.equals("paused")?"Continuar":v.phase.equals("idle")?"Iniciar":"Nueva captura"));refresh(stage.getRoot());previous=v;
        }
        stage.getViewport().apply();Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST);Gdx.gl.glColorMask(true,true,true,true);
        Gdx.gl.glClearColor(0,0,0,1);Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);stage.act(delta);stage.draw();
    }
    public void resize(int w,int h){stage.getViewport().update(w,h);}
    public void hide(){Gdx.input.setInputProcessor(null);if(PreflightChecks.view().busy)PreflightChecks.cancel();}
    public void dispose(){PreflightChecks.cancel();stage.dispose();}
}
