package ai.flow.app;

import ai.flow.common.ParamsInterface;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.FitViewport;

import static ai.flow.app.FlowUI.getPaddedButton;


public class TermsScreen extends ScreenAdapter {

    FlowUI appContext;
    ParamsInterface params = ParamsInterface.getInstance();
    Stage stage;
    TextButton acceptTerms;
    Label termsText;
    SpriteBatch batch;
    Table rootTable;
    ScrollPane scrollPane;
    /** Título, subtítulo, botón y texto. Se enseña solo el idioma del teléfono. */
    static final String[] ES = {
            "PELIGRO DE MUERTE",
            "Lee todo antes de aceptar",
            "ACEPTO EL RIESGO",
            "Software de investigación y desarrollo. No es un producto ni un piloto automático. NO es apto para carretera abierta: solo para circuito cerrado, sin tráfico ni personas.\n\n" +
                    "Un fallo puede causar un accidente con heridos o muertos. Conduces tú, siempre: manos en el volante, vista en la carretera y listo para corregir en cualquier momento.\n\n" +
                    "Lo que NO hace: no pisa el freno, no se para ante obstáculos, coches parados, peatones, semáforos ni señales, y no esquiva nada.\n\n" +
                    "Cuándo falla: curvas cerradas, obras, líneas borradas, sol de frente, lluvia, niebla, noche, cámara sucia o móvil caliente. Puede equivocarse o soltar el volante sin avisar.\n\n" +
                    "Pisar el freno NO suelta la dirección. Se suelta con la palanca del crucero, y siempre puedes girar tú con más fuerza. No hay cámara que vigile si estás atento.\n\n" +
                    "Cambiar el programa de la dirección puede dejarla inservible o sin asistencia. Probado en un solo coche.\n\n" +
                    "Lo usas bajo tu propia responsabilidad, sin garantía de ningún tipo. Cumplir la ley es cosa tuya.\n\n" +
                    "Software libre (GPLv3), derivado de flowpilot, openpilot y NotAutopilot. Los datos se quedan en el teléfono salvo que tú los copies.\n\n"
    };
    static final String[] EN = {
            "DANGER OF DEATH",
            "Read everything before accepting",
            "I ACCEPT THE RISK",
            "Research and development software. Not a product and not an autopilot. NOT fit for open roads: closed circuit only, with no traffic and no people.\n\n" +
                    "A failure can cause a crash with injuries or deaths. You are always the driver: hands on the wheel, eyes on the road, ready to correct at any moment.\n\n" +
                    "What it does NOT do: it does not press the brake, does not stop for obstacles, stopped cars, pedestrians, traffic lights or signs, and does not avoid anything.\n\n" +
                    "When it fails: tight bends, roadworks, worn lines, low sun, rain, fog, night, a dirty camera or a hot phone. It can be wrong or let go of the wheel without warning.\n\n" +
                    "Pressing the brake does NOT release the steering. The cruise stalk does, and you can always turn harder than it. No camera checks that you are paying attention.\n\n" +
                    "Changing the steering firmware can leave it unusable or without assistance. Tested on a single car.\n\n" +
                    "You use it at your own risk, with no warranty of any kind. Obeying the law is up to you.\n\n" +
                    "Free software (GPLv3), derived from flowpilot, openpilot and NotAutopilot. Data stays on the phone unless you copy it.\n\n"
    };
    final String[] textos = "es".equals(ai.flow.common.Idioma.ACTUAL) ? ES : EN;

    public TermsScreen(FlowUI appContext) {
        this.appContext = appContext;

        stage = new Stage(new FitViewport(1920, 1080));
        batch = new SpriteBatch();

        rootTable = new Table();
        rootTable.setFillParent(true);

        termsText = new Label(textos[3], appContext.skin);
        termsText.setAlignment(Align.center);
        termsText.setWrap(true);
        Container container = new Container(termsText);
        container.pad(20).width(1620);

        scrollPane = new ScrollPane(container, appContext.skin);
        scrollPane.setSmoothScrolling(true);

        acceptTerms = getPaddedButton(textos[2], appContext.skin, "blue", 5);
        acceptTerms.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                params.putBool("HasAcceptedTerms", true);
                appContext.setScreen(new SetUpScreen(appContext));
            }
        });

        rootTable.add(new Label(textos[0], appContext.skin, "default-font-bold-med", "white")).center().padTop(30);
        rootTable.row();
        rootTable.add(new Label(textos[1], appContext.skin, "default-font-bold-med", "white")).center().padTop(20);
        rootTable.row();
        rootTable.add(scrollPane).width(1720).pad(30);
        rootTable.row();
        rootTable.add(acceptTerms).center().pad(20);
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
        stage.dispose();
        params.dispose();
    }
}
