import { useState } from "react";
import { Link } from "react-router";
import { api } from "../api";
import AuthForm from "./AuthForm";

export default function RegisterPage() {
  const [done, setDone] = useState(false);

  if (done) {
    return (
      <section>
        <h2 className="mb-4 text-lg font-medium">Account created</h2>
        <p role="status">Your account is ready. <Link to="/login" className="underline">Log in</Link> to continue.</p>
      </section>
    );
  }
  return (
    <AuthForm
      title="Create an account"
      submitLabel="Register"
      checkRules
      onSubmit={async (email, password) => {
        await api("/bff/auth/register", { method: "POST", body: { email, password } });
        setDone(true);
      }}
      footer={<>Already registered? <Link to="/login" className="underline">Log in</Link></>}
    />
  );
}
