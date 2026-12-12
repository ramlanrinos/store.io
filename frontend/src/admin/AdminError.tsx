import { Link } from "react-router";
import { describeAdminError, isSessionError } from "./adminCatalog";

// An error on an admin page. An expired session gets a link to log in again.
export default function AdminError({ error }: { error: unknown }) {
  return (
    <p role="alert" className="mb-3 text-red-700">
      {describeAdminError(error)}{" "}
      {isSessionError(error) && <Link to="/login" className="underline">Log in</Link>}
    </p>
  );
}
