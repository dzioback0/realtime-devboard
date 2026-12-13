package com.example.realtimedevboard.board;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.Rectangle;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testas per naršyklės sąsają: prisijungimas, Run paspaudimas demo Java bloke, tikras rezultatas konsolėje;
 * antra naršyklės sesija (svečias carol) realiu laiku mato rezultatą ir naujus elementus.
 * Reikia Docker, Chrome ir sukurto kliento (npm --prefix frontend run build).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BrowserE2EIT {

    @LocalServerPort
    int port;
    private final List<WebDriver> drivers = new ArrayList<>();

    @AfterEach
    void quit() {
        drivers.forEach(WebDriver::quit);
    }

    /** Sąsaja perpiešia konsoles po kiekvienos socket žinutės, todėl surastas elementas patikros metu gali pasenti. */
    private static WebDriverWait waitFor(WebDriver driver, int seconds) {
        return (WebDriverWait) new WebDriverWait(driver, Duration.ofSeconds(seconds)).ignoring(StaleElementReferenceException.class);
    }

    /** Rodyklės galo rankenėlės centras yra ant elemento krašto (3 px paklaida). */
    private static boolean onBorder(Rectangle handle, Rectangle r) {
        double cx = handle.getX() + handle.getWidth() / 2.0, cy = handle.getY() + handle.getHeight() / 2.0;
        double left = r.getX(), right = r.getX() + r.getWidth(), top = r.getY(), bottom = r.getY() + r.getHeight();
        boolean nearBox = cx >= left - 3 && cx <= right + 3 && cy >= top - 3 && cy <= bottom + 3;
        double toEdge = Math.min(Math.min(Math.abs(cx - left), Math.abs(cx - right)), Math.min(Math.abs(cy - top), Math.abs(cy - bottom)));
        return nearBox && toEdge <= 3;
    }

    private WebDriver loggedIn(String user) {
        ChromeOptions options = new ChromeOptions().addArguments("--headless=new", "--window-size=1400,900");
        WebDriver driver = new ChromeDriver(options);
        drivers.add(driver);
        driver.get("http://localhost:" + port + "/");
        driver.findElement(By.name("username")).sendKeys(user);
        driver.findElement(By.name("password")).sendKeys(BoardApiTest.password(user));
        driver.findElement(By.cssSelector("button[type=submit]")).click();
        waitFor(driver, 10)
                .until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector(".el.CODE")));
        waitFor(driver, 10)
                .until(ExpectedConditions.attributeContains(By.id("live"), "class", "on"));
        return driver;
    }

    @Test
    void runJavaBlockFromBoardAndCollaborate() {
        assertThat(Files.exists(Path.of("src/main/resources/static/app.js")))
                .as("client not built: run `npm --prefix frontend ci && npm --prefix frontend run build`").isTrue();
        WebDriver alice = loggedIn("alice");
        WebDriver carol = loggedIn("carol");

        alice.findElement(By.cssSelector(".el.CODE .run")).click();
        By status = By.cssSelector(".el.CODE .console .status");
        String finalStatus = waitFor(alice, 60).until(d -> {
            String text = d.findElement(status).getText();
            return text.startsWith("RUNNING") || text.contains("nevykdyta") ? null : text;
        });
        assertThat(finalStatus).startsWith("SUCCESS");
        assertThat(alice.findElement(By.cssSelector(".el.CODE .console pre.stdout")).getText()).isEqualTo("Hello");

        // kita sesija gavo vykdymo rezultatą per WebSocket, neperkraudama puslapio
        waitFor(carol, 10).until(d -> d.findElement(status).getText().startsWith("SUCCESS"));
        assertThat(carol.findElement(By.cssSelector(".el.CODE .console pre.stdout")).getText()).isEqualTo("Hello");

        // Run dar kartą su sugadintu kodu: senas SUCCESS neturi vėl pasirodyti, kol vyksta naujas vykdymas
        WebElement code = alice.findElement(By.cssSelector(".el.CODE textarea"));
        code.clear();
        code.sendKeys("public class Main { int x = }");
        alice.findElement(By.cssSelector(".el.CODE .run")).click();
        List<String> seen = new ArrayList<>();
        String rerun = waitFor(alice, 60).pollingEvery(Duration.ofMillis(50)).until(d -> {
            String text = d.findElement(status).getText();
            seen.add(text);
            return text.startsWith("RUNNING") ? null : text;
        });
        assertThat(rerun).startsWith("COMPILATION_ERROR");
        assertThat(seen).noneMatch(t -> t.startsWith("SUCCESS"));

        int before = carol.findElements(By.cssSelector(".el")).size();
        alice.findElement(By.cssSelector("[data-add=TEXT]")).click();
        waitFor(carol, 10).until(d -> d.findElements(By.cssSelector(".el")).size() == before + 1);

        // teksto bloko dydžio keitimas kampo rankenėle pasiekia kitą sesiją
        WebElement text = alice.findElements(By.cssSelector(".el.TEXT")).getLast();
        int textWidth = text.getSize().getWidth();
        new Actions(alice).dragAndDropBy(text.findElement(By.cssSelector(".resize")), 60, 30).perform();
        String textId = text.getAttribute("data-id");
        waitFor(carol, 10).until(d -> d.findElement(By.cssSelector(".el[data-id='" + textId + "']"))
                .getSize().getWidth() == textWidth + 60);

        // apskritimas: dydis keičiamas kampo rankenėle, dvigubas paspaudimas leidžia įrašyti užrašą viduje
        alice.findElement(By.cssSelector("[data-add=SHAPE][data-shape=CIRCLE]")).click();
        WebElement circle = waitFor(alice, 10)
                .until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector(".el.SHAPE.CIRCLE")));
        new Actions(alice).dragAndDropBy(circle.findElement(By.cssSelector(".resize")), 80, 40).perform();
        waitFor(carol, 10).until(d -> d.findElements(By.cssSelector(".el.SHAPE.CIRCLE")).stream()
                .anyMatch(c -> c.getCssValue("width").equals("200px") && c.getCssValue("height").equals("160px")));
        new Actions(alice).doubleClick(circle).sendKeys("API").perform();
        waitFor(carol, 10).until(d -> d.findElements(By.cssSelector(".el.SHAPE.CIRCLE .label")).stream()
                .anyMatch(l -> "API".equals(l.getDomProperty("value"))));

        // rodyklė: numetus jos galą ant stačiakampio, galas prikabinamas; perkėlus stačiakampį, galas juda kartu (mato ir carol)
        alice.findElement(By.cssSelector("[data-add=SHAPE][data-shape=RECT]")).click();
        WebElement rect = waitFor(alice, 10).until(d -> d.findElements(By.cssSelector(".el.SHAPE:not(.CIRCLE)")).stream()
                .reduce((a, b) -> b).orElse(null));
        new Actions(alice).dragAndDropBy(rect, 700, 250).perform(); // į tuščią lentos vietą
        alice.findElement(By.cssSelector("[data-add=ARROW]")).click();
        WebElement arrow = waitFor(alice, 10).until(d -> d.findElements(By.cssSelector(".el.ARROW")).stream()
                .reduce((a, b) -> b).orElse(null));
        new Actions(alice).moveToElement(arrow.findElement(By.cssSelector(".handle.end"))).clickAndHold()
                .moveToElement(rect).release().perform();

        By carolEnd = By.cssSelector(".el[data-id='" + arrow.getAttribute("data-id") + "'] .handle.end");
        By carolRect = By.cssSelector(".el[data-id='" + rect.getAttribute("data-id") + "']");
        waitFor(carol, 10).until(d -> onBorder(d.findElement(carolEnd).getRect(), d.findElement(carolRect).getRect()));
        int rectYBefore = carol.findElement(carolRect).getRect().getY();
        new Actions(alice).dragAndDropBy(rect, 0, 150).perform();
        waitFor(carol, 10).until(d -> d.findElement(carolRect).getRect().getY() == rectYBefore + 150
                && onBorder(d.findElement(carolEnd).getRect(), d.findElement(carolRect).getRect()));

        // išsaugota: perkrovus rodomas išsaugotas rezultatas
        carol.navigate().refresh();
        WebElement console = waitFor(carol, 10)
                .until(ExpectedConditions.visibilityOfElementLocated(status));
        assertThat(console.getText()).startsWith("COMPILATION_ERROR");
    }
}
