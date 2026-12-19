import express from "express";
import cors from "cors";

const app = express();

app.use(cors());
app.use(express.json());
app.use(express.urlencoded({ extended: false }));

app.get("/", (req, res) => {
  res.json({ ok: true });
});

app.post("/token", async (req, res) => {
  try {
    const deviceCode = String(
      req.body.device_code || ""
    ).trim();

    if (!deviceCode) {
      return res.status(400).json({
        error: "device_code_required"
      });
    }

    const form = new URLSearchParams();

    form.set("grant_type", "device_code");
    form.set("code", deviceCode);
    form.set(
      "client_id",
      process.env.YANDEX_CLIENT_ID
    );
    form.set(
      "client_secret",
      process.env.YANDEX_CLIENT_SECRET
    );

    const response = await fetch(
      "https://oauth.yandex.ru/token",
      {
        method: "POST",
        headers: {
          "Content-Type":
            "application/x-www-form-urlencoded"
        },
        body: form.toString()
      }
    );

    const result = await response.text();

    return res
      .status(response.status)
      .type("application/json")
      .send(result);
  } catch (error) {
    return res.status(500).json({
      error: "server_error"
    });
  }
});

const port = process.env.PORT || 3000;

app.listen(port, "0.0.0.0", () => {
  console.log(
    `Server started on port ${port}`
  );
});
