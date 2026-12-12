import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

/**
 * XSD validation of one XML file (JDK only; run as a source file: java XsdCheck.java <xsd> <xml>).<br>
 * Prints every warning / error with its line and "XSD OK" or "XSD FAILED, n"; exit code 0 / 1 (2 - bad arguments or unreadable files).
 */
public class XsdCheck
{
	public static void main(String[] args)
	{
		if (args.length != 2)
		{
			System.out.println("usage: java XsdCheck.java <xsd> <xml>");
			System.exit(2);
		}
		final List<String> problems = new ArrayList<>();
		try
		{
			final SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
			final Schema schema = factory.newSchema(new File(args[0]));
			final Validator validator = schema.newValidator();
			validator.setErrorHandler(new ErrorHandler()
			{
				@Override
				public void warning(SAXParseException e)
				{
					problems.add("warning line " + e.getLineNumber() + ": " + e.getMessage());
				}

				@Override
				public void error(SAXParseException e)
				{
					problems.add("error line " + e.getLineNumber() + ": " + e.getMessage());
				}

				@Override
				public void fatalError(SAXParseException e)
				{
					problems.add("fatal line " + e.getLineNumber() + ": " + e.getMessage());
				}
			});
			validator.validate(new StreamSource(new File(args[1])));
		}
		catch (Exception e)
		{
			problems.add("exception: " + e);
		}
		for (String p : problems)
		{
			System.out.println(p);
		}
		System.out.println(problems.isEmpty() ? "XSD OK" : "XSD FAILED, " + problems.size());
		System.exit(problems.isEmpty() ? 0 : 1);
	}
}
