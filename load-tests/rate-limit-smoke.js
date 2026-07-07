import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  vus: 10,
  duration: "15s",
  thresholds: {
    http_req_failed: ["rate<0.05"],
    http_req_duration: ["p(95)<1000"]
  }
};

const baseUrl = __ENV.BASE_URL || "http://localhost:7171";

export default function () {
  const response = http.post(
    `${baseUrl}/api/auth/send-otp`,
    JSON.stringify({ destination: "demo@example.com" }),
    {
      headers: {
        "Content-Type": "application/json",
        "X-Forwarded-For": "203.0.113.10"
      }
    }
  );

  check(response, {
    "status is 200 or 429": (r) => r.status === 200 || r.status === 429,
    "rate limit headers present": (r) => !!r.headers["X-RateLimit-Limit"]
  });

  sleep(1);
}
