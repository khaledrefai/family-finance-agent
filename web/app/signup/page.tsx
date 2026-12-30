import { redirect } from "next/navigation";

// Demo only: new families can't sign up, so an old /signup link goes to the login page and its demo family.
export default function SignupPage() {
  redirect("/login");
}
