import { Link, useNavigate } from "react-router";
import { homePath, useAuth } from "../auth/AuthContext";
import AuthForm from "./AuthForm";

export default function LoginPage() {
  const { login } = useAuth();
  const navigate = useNavigate();
  return (
    <AuthForm
      title="Log in"
      submitLabel="Log in"
      checkRules={false}
      onSubmit={async (email, password) => {
        const user = await login(email, password);
        navigate(homePath(user.role), { replace: true }); // customer and admin land on different pages
      }}
      footer={<>No account yet? <Link to="/register" className="underline">Register</Link></>}
    />
  );
}
